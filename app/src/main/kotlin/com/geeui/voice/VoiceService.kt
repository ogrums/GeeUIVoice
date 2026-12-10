package com.geeui.voice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import com.geeui.voice.audio.VadConfig

/**
 * adb shell am start -n com.geeui.voice/.VoiceActivity \
 *   -e host http://192.168.1.10:13305/api/v1 \
 *   -e model Whisper-Small \
 *   -e chat <id-du-llm> \
 *   -e tts kokoro \
 *   -e voice ff_siwis \
 *   -e sidecar http://nimbus:13306 \
 *   -e cosy_model Fun-CosyVoice3-0.5B-2512 \
 *   -e phonon http://nimbus:8880 \
 *   -e phonon_voice Hélène
 * Phonon (Gradium, Docker ptts-openai-server) replaces Kokoro when phonon is set; empty means off.
 * Kokoro stays on Lemonade. A short non-neutral line uses the sidecar when /health answered.
 * Une nouvelle commande START réapplique les extras présents. Un extra absent ne les efface pas.
 */
class VoiceService : Service() {
    private var loop: VoiceLoop? = null
    private val outDir: java.io.File? get() = getExternalFilesDir("voicetest")
    private var host = "http://nimbus:13305/api/v1"
    private var model = com.geeui.voiceemo.HostConfig.STT
    private var chat = "gemma4e-flash-e2b-FLM"
    private var tts = "kokoro-v1"
    private var voice = ""
    private var prompt = com.geeui.voice.engine.LemonadeClient.SPOKEN + " " + com.geeui.voiceemo.FRENCH_EMOTION_SYSTEM_PROMPT
    private var sidecar = com.geeui.voiceemo.HostConfig.SIDECAR
    private var cosyModel = com.geeui.voice.engine.CosyTts.MODEL
    private var phonon = ""
    private var phononVoice = com.geeui.voice.engine.PhononTts.VOICE
    private val vad = mutableMapOf<String, String?>()
    /** Extra "vision" = "0" : jamais de photo, même sur « qu'est-ce que tu vois ? ». */
    private var vision = true
    /** Extra "initiative" = "0" coupe la lecture de /v1/robot/pending. */
    private var initiative = true
    /** "auto" (default), "wake", or "continuous". */
    private var listenMode = "auto"
    /** "hirux", "dobby", or "both" (default). */
    private var wakeWord = "both"
    private var listenFace = com.geeui.voice.bus.LISTEN_FACE
    private var thinkFace = com.geeui.voice.bus.THINK_FACE
    private var backendFace = ""
    private var idleFaces = ""
    private var idleInterval = ""
    private var dobbyGate = "auto"
    /** Extra "hermes" = "off" : pas de « confie à Hermes », pas de lumière de résultat. */
    private var hermes = true
    private var hermesToken = ""
    /** Extra "face_recog" = "on" : reconnaissance des visages au mot de réveil (off par défaut). */
    private var faceRecog = false
    private var faceThreshold = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startInForeground()
        if (intent?.action == ACTION_REFRESH) {
            // Sent by VoiceActivity when it comes to the front: Android 11 re-evaluates the
            // camera / microphone right of the foreground service on this start, while the
            // app is visible. A service first started in the background (adb, boot) gets it here.
            EventLog.add("service : droits caméra/micro rafraîchis (écran visible)")
            return START_STICKY
        }
        if (intent?.action == ACTION_STOP) {
            stopMic()
            return START_STICKY
        }
        if (intent?.action == ACTION_TEST_WAV) {
            val path = intent.getStringExtra("path")?.trim().orEmpty()
            val dir = outDir ?: cacheDir
            dir.mkdirs()
            val running = loop
            if (running == null) {
                java.io.File(dir, "result.json").writeText(
                    com.geeui.voice.session.WavTestResult.fail(path, "boucle inactive : démarrez d'abord GeeUIVoice (START)").toJson(),
                )
                java.io.File(dir, "status.txt").writeText("error\n")
            } else {
                running.enqueueWavTest(path, dir)
            }
            return START_STICKY
        }
        if (intent?.action == ACTION_START) {
            intent.getStringExtra("host")?.let { host = it }
            intent.getStringExtra("model")?.let { model = it }
            intent.getStringExtra("chat")?.let { chat = it }
            intent.getStringExtra("tts")?.let { tts = it }
            intent.getStringExtra("voice")?.let { voice = it }
            intent.getStringExtra("prompt")?.let { prompt = it }
            intent.getStringExtra("sidecar")?.let {
                sidecar = com.geeui.voiceemo.HostConfig.orDefault(it, com.geeui.voiceemo.HostConfig.SIDECAR)
            }
            intent.getStringExtra("cosy_model")?.let { cosyModel = it }
            intent.getStringExtra("phonon")?.let { phonon = it.trim().trimEnd('/') }
            intent.getStringExtra("phonon_voice")?.let {
                phononVoice = it.trim().ifEmpty { com.geeui.voice.engine.PhononTts.VOICE }
            }
            intent.getStringExtra("vision")?.let { vision = it.trim() !in setOf("0", "false", "non") }
            for (key in VAD_KEYS) intent.getStringExtra(key)?.let { vad[key] = it }
            intent.getStringExtra("initiative")?.let { initiative = it.trim() !in setOf("0", "false", "non") }
            intent.getStringExtra("listen_mode")?.let { listenMode = it }
            intent.getStringExtra("wake_word")?.let { wakeWord = it }
            intent.getStringExtra("listen_face")?.let { listenFace = it }
            intent.getStringExtra("backend_face")?.let { backendFace = it }
            intent.getStringExtra("think_face")?.let { thinkFace = it }
            intent.getStringExtra("idle_faces")?.let { idleFaces = it }
            intent.getStringExtra("idle_face_interval")?.let { idleInterval = it }
            intent.getStringExtra("talk_face")?.let {
                com.geeui.voice.bus.DialogueFaces.speakDuringTalk = com.geeui.voice.bus.DialogueFaces.parseTalkFace(it)
            }
            intent.getStringExtra("idle_video")?.let { VoiceHud.idleVideo = com.geeui.voice.bus.IdleVideo.parse(it) }
            intent.getStringExtra("dobby_gate")?.let { dobbyGate = it }
            intent.getStringExtra("hermes")?.let { hermes = it.trim().lowercase() !in setOf("0", "false", "non", "off") }
            intent.getStringExtra("hermes_token")?.let { hermesToken = it.trim() }
            // Saved in the settings: a restart (or a START without these extras) keeps them.
            val face = VoiceSettings.face(this, intent)
            faceRecog = VoiceSettings.isOn(face.first)
            faceThreshold = face.second
            if (faceRecog && !VoiceHud.visible) {
                EventLog.add("visage : service démarré sans l'écran GeeUIVoice au premier plan ; si Android bloque la caméra, ouvrir l'écran une fois")
            }
            intent.getStringExtra("face_backend")?.let { RuxFaceLink.backend = com.geeui.voice.bus.FaceBackend.parse(it) }
            loop?.stop()
            loop = VoiceLoop(
                AidlBus(this), host, cacheDir, VadConfig.from(vad).toVad(), model, chat, tts, voice, prompt, this,
                sidecar, cosyModel, phonon, phononVoice, initiative, listenMode, wakeWord,
                listenFace, thinkFace, backendFace, idleFaces, idleInterval, vision, dobbyGate,
                hermes, hermesToken, faceRecog, faceThreshold,
            )
            loop?.start()
            VoiceHud.running = true
        }
        return START_STICKY
    }

    private fun stopMic() {
        loop?.stop()
        loop = null
        VoiceHud.running = false
        VoiceHud.mode = "idle"
        VoiceHud.level = 0f
        VoiceHud.mic = false
        VoiceHud.line = "micro coupé"
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        loop?.stop()
        loop = null
        VoiceHud.running = false
        super.onDestroy()
    }

    /** Microphone + camera types (Android 11+): the face look at wake uses the camera from the service. */
    private fun startInForeground() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                startForeground(
                    1,
                    note(),
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA,
                )
                return
            } catch (e: Exception) {
                android.util.Log.w("GeeUIVoice", "startForeground micro+caméra refusé : ${e.message}")
            }
        }
        startForeground(1, note())
    }

    private fun note(): Notification {
        val mgr = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            mgr.createNotificationChannel(
                NotificationChannel("voice", "GeeUIVoice", NotificationManager.IMPORTANCE_LOW),
            )
        }
        return Notification.Builder(this, "voice")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("GeeUIVoice")
            .setContentText(if (VoiceHud.mic) "micro ouvert" else "micro coupé")
            .build()
    }

    companion object {
        const val ACTION_START = "com.geeui.voice.START"
        const val ACTION_STOP = "com.geeui.voice.STOP"
        const val ACTION_REFRESH = "com.geeui.voice.FGS_REFRESH"
        const val ACTION_TEST_WAV = com.geeui.voice.session.WavTestAccess.ACTION
        private val VAD_KEYS = listOf("vad_threshold", "vad_start_ms", "vad_hangover_ms", "vad_min_ms", "vad_max_ms", "vad_preroll_ms")

        @Volatile private var instance: VoiceService? = null

        fun loopOrNull(): VoiceLoop? = instance?.loop
    }
}
