/** Service Android qui fait tourner la boucle vocale en arrière-plan, même sans écran ouvert. */
package com.geeui.voice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import com.geeui.voice.audio.VadConfig

/** Service de l'application : il démarre et arrête la boucle vocale, lit les options de lancement (serveurs, visages, mot de réveil…) et reste joignable pour les tests. */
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
    /** Si faux, le robot ne prendra jamais de photo. */
    private var vision = true
    /** Si vrai, le robot interroge le sidecar pour d'éventuelles phrases à dire de lui-même. */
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
    /** Si vrai, on peut confier une tâche à Hermes. */
    private var hermes = true
    private var hermesToken = ""

    /** Non utilisé : ce service ne se lie pas à un autre écran par ce moyen. */
    override fun onBind(intent: Intent?): IBinder? = null

    /** Prépare le service au premier lancement. */
    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    /** Lit les options, arrête une boucle précédente si besoin, et en démarre une nouvelle. */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(1, note())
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
            intent.getStringExtra("face_backend")?.let { RuxFaceLink.backend = com.geeui.voice.bus.FaceBackend.parse(it) }
            loop?.stop()
            loop = VoiceLoop(
                AidlBus(this), host, cacheDir, VadConfig.from(vad).toVad(), model, chat, tts, voice, prompt, this,
                sidecar, cosyModel, phonon, phononVoice, initiative, listenMode, wakeWord,
                listenFace, thinkFace, backendFace, idleFaces, idleInterval, vision, dobbyGate,
                hermes, hermesToken,
            )
            loop?.start()
            VoiceHud.running = true
        }
        return START_STICKY
    }

    /** Arrête la boucle et le micro. */
    private fun stopMic() {
        loop?.stop()
        loop = null
        VoiceHud.running = false
        VoiceHud.mode = "idle"
        VoiceHud.level = 0f
        VoiceHud.mic = false
        VoiceHud.line = "micro coupé"
    }

    /** Arrête tout proprement quand le service est détruit. */
    override fun onDestroy() {
        if (instance === this) instance = null
        loop?.stop()
        loop = null
        VoiceHud.running = false
        super.onDestroy()
    }

    /** Ajoute une ligne de diagnostic visible à l'écran. */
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
        const val ACTION_TEST_WAV = com.geeui.voice.session.WavTestAccess.ACTION
        private val VAD_KEYS = listOf("vad_threshold", "vad_start_ms", "vad_hangover_ms", "vad_min_ms", "vad_max_ms", "vad_preroll_ms")

        @Volatile private var instance: VoiceService? = null

        /** Donne la boucle en cours, ou rien si le service n'est pas démarré. Sert aux tests. */
        fun loopOrNull(): VoiceLoop? = instance?.loop
    }
}
