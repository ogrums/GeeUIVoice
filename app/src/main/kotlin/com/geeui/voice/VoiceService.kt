/** Android service that runs the voice loop in the background, even with no screen open. */
package com.geeui.voice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import com.geeui.voice.audio.VadConfig

/** The app service: it starts and stops the voice loop, reads the launch options (servers, faces, wake word, and so on), and stays reachable for tests. */
class VoiceService : Service() {
    private var loop: VoiceLoop? = null
    private var robotWs: com.geeui.voice.bus.RobotWsClient? = null
    private var robotWsOn = false
    private var robotWsToken = ""
    private val outDir: java.io.File? get() = getExternalFilesDir("voicetest")
    private var model = com.geeui.voiceemo.HostConfig.STT
    private var chat = "gemma4e-flash-e2b-FLM"
    private var tts = "kokoro-v1"
    private var voice = ""
    private var prompt = com.geeui.voice.engine.LemonadeClient.SPOKEN + " " + com.geeui.voiceemo.FRENCH_EMOTION_SYSTEM_PROMPT
    private var sidecar = com.geeui.voiceemo.HostConfig.SIDECAR
    private var cosyModel = com.geeui.voice.engine.CosyTts.MODEL
    /** Réglage tts_stream : on (défaut) = lecture en flux PCM via sidecar avec repli MP3, off = MP3. */
    private var ttsStream = "on"
    private val vad = mutableMapOf<String, String?>()
    /** If false, the robot will never take a photo. */
    private var vision = true
    /** If true, the robot asks the sidecar for any sentences it should say on its own. */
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
    /** If true, a task can be handed to Hermes. */
    private var hermes = true
    private var hermesToken = ""
    /** Extra "face_recog" = "on" : reconnaissance des visages au mot de réveil (off par défaut). */
    private var faceRecog = false
    private var faceThreshold = ""
    private var followUpListen = com.geeui.voice.session.FollowUpListen.DEFAULT

    /** Unused: this service does not bind to another screen this way. */
    override fun onBind(intent: Intent?): IBinder? = null

    /** Prepares the service on first start. */
    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    /** Reads the options, stops a previous loop if needed, and starts a new one. */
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
            // Anciens réglages (host/lemonade, phonon) lus sans erreur mais ignorés : tout passe par le sidecar.
            val legacy = VoiceSettings.readLegacy(this, intent)
            if (legacy.isNotEmpty()) {
                EventLog.add("réglages directs ignorés (${legacy.keys.joinToString(",")}) : tout passe par le sidecar")
            }
            intent.getStringExtra("model")?.let { model = it }
            intent.getStringExtra("chat")?.let { chat = it }
            intent.getStringExtra("tts")?.let { tts = it }
            intent.getStringExtra("voice")?.let { voice = it }
            intent.getStringExtra("prompt")?.let { prompt = it }
            val sidecarExtra = intent.getStringExtra("sidecar")
            val sidecarSaved = getSharedPreferences("geeui_voice", MODE_PRIVATE).getString("sidecar", null)
            sidecar = com.geeui.voice.engine.SidecarEndpoint.baseUrl(sidecarExtra ?: sidecarSaved)
            intent.getStringExtra("cosy_model")?.let { cosyModel = it }
            // Le menu envoie toujours tts_stream ; sans extra, on garde la valeur enregistrée (on par défaut).
            val streamExtra = intent.getStringExtra("tts_stream")?.trim()
            ttsStream = if (!streamExtra.isNullOrEmpty()) streamExtra
            else getSharedPreferences("geeui_voice", MODE_PRIVATE).getString("tts_stream", null)?.trim()?.ifEmpty { null } ?: "on"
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
            intent.getStringExtra("shutter_fx")?.let { RuxFaceLink.shutterFx = com.geeui.voice.bus.ShutterFx.parse(it) }
            intent.getStringExtra("follow_up_listen")?.let { followUpListen = it }
            intent.getStringExtra("robot_ws")?.let { robotWsOn = VoiceSettings.isOn(it) }
            intent.getStringExtra("robot_ws_token")?.let { robotWsToken = it.trim() }
            loop?.stop()
            robotWs?.stop()
            robotWs = null
            val bus = AidlBus(this)
            loop = VoiceLoop(
                bus, host, cacheDir, VadConfig.from(vad).toVad(), model, chat, tts, voice, prompt, this,
                sidecar, cosyModel, phonon, phononVoice, initiative, listenMode, wakeWord,
                listenFace, thinkFace, backendFace, idleFaces, idleInterval, vision, dobbyGate,
                hermes, hermesToken, faceRecog, faceThreshold,
                followUpListen,
                VoiceSettings.isOn(ttsStream),
            )
            loop?.start()
            if (robotWsOn) {
                robotWs = com.geeui.voice.bus.RobotWsClient(
                    sidecarUrl = sidecar,
                    bus = bus,
                    token = robotWsToken,
                    log = { EventLog.add(it) },
                ).also { it.start() }
            }
            VoiceHud.running = true
        }
        return START_STICKY
    }

    /** Stops the loop and the microphone. */
    private fun stopMic() {
        loop?.stop()
        loop = null
        robotWs?.stop()
        robotWs = null
        VoiceHud.running = false
        VoiceHud.mode = "idle"
        VoiceHud.level = 0f
        VoiceHud.mic = false
        VoiceHud.line = "micro coupé"
    }

    /** Stops everything cleanly when the service is destroyed. */
    override fun onDestroy() {
        if (instance === this) instance = null
        loop?.stop()
        loop = null
        robotWs?.stop()
        robotWs = null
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

        /** Returns the current loop, or nothing if the service is not started. Used for tests. */
        fun loopOrNull(): VoiceLoop? = instance?.loop
    }
}
