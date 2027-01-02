/** Heart of the app: the voice loop (microphone, wake, chat, faces, lights) and the voice player. */
package com.geeui.voice

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.content.Context
import com.geeui.voice.audio.EnergyVad
import com.geeui.voice.audio.VadConfig
import com.geeui.voice.engine.CosyTts
import com.geeui.voice.engine.LemonadeChat
import com.geeui.voice.engine.LemonadeClient
import com.geeui.voice.engine.EmotionStt
import com.geeui.voice.engine.SidecarEndpoint
import com.geeui.voice.engine.LemonadeTts
import com.geeui.voice.engine.PlannedTts
import com.geeui.voice.engine.TextToSpeech
import com.geeui.voice.engine.TtsPlan
import com.geeui.voice.bus.DialogueFaces
import com.geeui.voice.session.DobbyPhrase
import com.geeui.voice.session.LiveTurn
import com.geeui.voice.session.parseWakeSource
import com.geeui.voice.session.VoiceSession
import com.geeui.voice.session.WavTestResult
import com.geeui.voice.session.WavTestTurn
import com.geeui.voice.engine.TimingChat
import com.geeui.voice.engine.TimingTts
import com.geeui.voiceemo.Mood
import android.util.Log
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** Main robot loop: it listens, transcribes, chats, speaks, changes the face, and watches the antenna light. It is started and stopped with the service. */
class VoiceLoop(
    private val bus: com.geeui.voice.bus.RobotBus,
    private val cacheDir: File,
    vad: EnergyVad = VadConfig().toVad(),
    sttModel: String = "Whisper-Small",
    chatModel: String = "",
    ttsModel: String = "kokoro",
    voice: String = "",
    prompt: String = com.geeui.voice.engine.LemonadeClient.SPOKEN,
    audio: Context,
    sidecarRaw: String = com.geeui.voiceemo.HostConfig.SIDECAR,
    cosyModel: String = CosyTts.MODEL,
    /** Ask the sidecar every 15 s, when idle, if the robot should speak first. */
    private val initiative: Boolean = true,
    listenMode: String = "auto",
    wakeWord: String = "both",
    listenFace: String = com.geeui.voice.bus.LISTEN_FACE,
    thinkFace: String = com.geeui.voice.bus.THINK_FACE,
    backendFace: String = "",
    idleFaces: String = "",
    idleInterval: String = "",
    vision: Boolean = true,
    /** "auto" (default): the Dobby gate follows the room noise. A number keeps a fixed RMS gate. */
    dobbyGateSetting: String = "auto",
    /** « Confie à Hermes … » through the sidecar (/hermes/…), light while a result waits. */
    hermes: Boolean = true,
    /** Optional X-Hermes-Token for the sidecar /hermes routes (HERMES_TASKS_TOKEN). */
    private val hermesToken: String = "",
    /** Face recognition at wake time (YuNet + SFace on the NPU, local gallery). Off by default. */
    faceRecognition: Boolean = false,
    /** SFace cosine threshold; blank = [com.geeui.voice.face.FaceStore.DEFAULT_THRESHOLD]. */
    faceThreshold: String = "",
    /** Seconds the mic stays open after each reply (follow_up_listen). "0"/"off" = old behaviour. */
    followUpListen: String = com.geeui.voice.session.FollowUpListen.DEFAULT,
    /** Lecture en flux PCM de la voix (réglage tts_stream). Faux = chemin actuel MP3 + fichier + MediaPlayer. */
    private val ttsStream: Boolean = false,
) {
    private val camera = if (vision) RobotCamera(audio) else null
    /** One photo per accepted wake, never stored; greets a known person before the answer. */
    private val faces = if (faceRecognition) {
        com.geeui.voice.face.FaceRecognizer(audio, com.geeui.voice.face.FaceStore.parseThreshold(faceThreshold)).also { rec ->
            rec.shutter = object : com.geeui.voice.face.FaceRecognizer.ShutterHook {
                override fun enabled() = RuxFaceLink.shutterOn(audio)
                override fun begin(countdown: Int, shots: Int) = RuxFaceLink.shutterBegin(audio, countdown, shots)
                override fun shot(n: Int, of: Int) = RuxFaceLink.shutterShot(audio, n, of)
                override fun end() = RuxFaceLink.shutterEnd(audio)
            }
        }
    } else null
    private val sidecar = SidecarEndpoint.baseUrl(sidecarRaw)
    private val appContext = audio
    /** Client unique vers le sidecar (<sidecar>/v1) : chat, liste des modèles, STT et voix. */
    private val client = LemonadeClient(
        SidecarEndpoint.v1(sidecar),
        sttModel = sttModel,
        chatModel = chatModel,
        ttsModel = ttsModel,
        systemPrompt = prompt,
    )
    private val plan = TtsPlan()
    private val sidecarOk = AtomicLong(0)
    /** Mis à jour uniquement quand GET /health renvoie 2xx ET cosyvoice_enabled=true. */
    private val cosyOk = AtomicLong(0)
    private val sidecarTts = LemonadeTts(client, voice, plan)
    private val cosy = CosyTts(plan) { text, emotion ->
        postCosy(sidecar, cosyModel, text, emotion)
    }
    private val clips = PlannedTts(plan, sidecarTts, cosy)
    // Voix via le sidecar (/v1/audio/speech) : flux PCM avec repli MP3 automatique, sauf si CosyVoice est actif.
    private val player = PlayingTts(
        clips, cacheDir, audio, { plan.prosody },
        streamSource = if (ttsStream) sidecarTts else null,
        streamWanted = { plan.engine != com.geeui.voiceemo.TtsEngine.COSYVOICE },
    )
    private val tts = TimingTts(player)
    // Transcription uniquement par le sidecar, sans repli direct vers Lemonade.
    private val stt = EmotionStt(client, fallback = null) { ok ->
        if (!ok) {
            sidecarOk.set(0)
            cosyOk.set(0)
        }
    }
    private val timingChat = TimingChat(LemonadeChat(client))
    private val hermesDesk = if (hermes && sidecar.isNotBlank()) {
        com.geeui.voice.session.HermesDesk(
            get = { path -> hermesCall("GET", path, null, readMs = 5_000) },
            // The summary of a long result can take a while on the chat model (cold start).
            post = { path, json -> hermesCall("POST", path, json, readMs = 70_000) },
        )
    } else null
    private val session = VoiceSession(
        bus,
        tts,
        timingChat,
        mood = Mood(),
        plan = plan,
        audioAffect = { stt.lastAudioAffect },
        fusion = com.geeui.voiceemo.EmotionFusion(),
        allowedActions = { stt.lastAllowedActions },
        camera = camera?.let { cam ->
            {
                VoiceHud.line = "je regarde…"
                // "Photo taken" animation (setting shutter_fx): begin now, shot at the real capture, end only if no photo was taken.
                val fx = RuxFaceLink.shutterOn(audio)
                var shotDone = false
                if (fx) RuxFaceLink.shutterBegin(audio, 0, 1)
                val jpeg = cam.snapshot(if (fx) ({ shotDone = true; RuxFaceLink.shutterShot(audio, 1, 1) }) else null)
                if (fx && !shotDone) RuxFaceLink.shutterEnd(audio)
                VoiceHud.diag = if (jpeg == null) "caméra : ${cam.lastError}" else "photo ${jpeg.size / 1024} Ko"
                jpeg
            }
        },
        hermes = hermesDesk,
        greeting = {
            faces?.greeter?.take(
                System.currentTimeMillis(),
                java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY),
            )
        },
        faces = faces?.let { rec ->
            com.geeui.voice.face.FaceVoice(object : com.geeui.voice.face.FaceDesk {
                override fun recent(): String? = rec.recent()
                override fun whoIsThere(): String? = rec.lookNow().also { EventLog.add(it.summary()) }.name
                override fun enroll(name: String): Int {
                    val (added, err) = rec.enrollSamples(name)
                    EventLog.add("visage : enrôlement $name $added échantillon(s)" + if (err.isNotEmpty()) " ($err)" else "")
                    return added
                }
                override fun forget(name: String): Boolean = rec.forget(name).also {
                    EventLog.add("visage : $name oublié=$it")
                }
            })
        },
        speaker = { stt.lastSpeakerName },
        sidecarOkAt = {
            val now = System.currentTimeMillis()
            if (sidecar.isNotBlank() && now - sidecarOk.get() > 5_000L) pingSidecar(sidecar)
            cosyOk.get()
        },
    )
    private val live = LiveTurn(vad, stt, tts, session)
    private val vadThreshold = vad.threshold
    private var turns: ExecutorService = newTurns()
    private var ticker: ScheduledExecutorService = newTicker()
    private val gazeTracker = com.geeui.voice.face.GazeTracker()
    private val gazeBusy = AtomicBoolean(false)
    @Volatile private var gazeWasActive = false
    private var gazeWorker: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "geeui-gaze").apply { isDaemon = true }
    }
    private val poller = com.geeui.voice.session.InitiativePoller(
        fetch = { fetchPending() },
        ack = { id, status ->
            httpPostJson(sidecar.trimEnd('/') + "/v1/robot/ack", "{\"id\":\"$id\",\"status\":\"$status\"}")
        },
        idle = {
            // Initiative can speak at rest even when the mic is yielded to Lex.
            running.get() && VoiceHud.mode == "idle" && !VoiceHud.playing &&
                session.state == com.geeui.voice.session.Dialogue.Idle
        },
        say = { text ->
            VoiceHud.heard = ""
            VoiceHud.answer = text
            VoiceHud.line = text
            session.say(text)
        },
        onMood = { label -> restFace(label) },
        onMoodVector = { mv ->
            com.geeui.voiceemo.EmotionProsody.moodEnergy = mv.energy
            if (RuxFaceLink.active(appContext)) RuxFaceLink.mood(appContext, mv.energy, mv.valence, mv.curiosity)
        },
    )
    /** Updates the rest face from the mood sent by the sidecar. */
    private fun restFace(label: String) {
        val rest = com.geeui.voice.bus.RestFace
        val face = rest.forMood(label)
        if (face == rest.current) return
        val resting = VoiceHud.face.isBlank() || rest.isRest(VoiceHud.face)
        rest.current = face
        val inDialogue = VoiceHud.mode in setOf("hear", "think", "talk") || VoiceHud.playing
        if (resting && !inDialogue) bus.showFace(face)
    }

    /** Asks the sidecar whether there is a sentence to say on its own, and uses that to read the mood too. */
    @Volatile private var pendingMissingUntil = 0L

    private fun fetchPending(now: Long = System.currentTimeMillis()): String? {
        if (now < pendingMissingUntil) return null
        val (code, body) = httpGetCode(sidecar.trimEnd('/') + "/v1/robot/pending")
        if (code == 404) {
            if (pendingMissingUntil == 0L) EventLog.add("initiative: /v1/robot/pending absent (404), nouvel essai dans 10 min")
            pendingMissingUntil = now + PENDING_MISSING_BACKOFF_MS
        } else if (code in 200..299) {
            pendingMissingUntil = 0L
        }
        return body
    }

    /** Unread Hermes results last seen, and whether this app lit the antenna for them. */
    @Volatile private var hermesUnread = 0
    @Volatile private var hermesLit = false
    @Volatile private var hermesSeen = ""
    private val hermesLight = com.geeui.voice.bus.HermesLight()

    /** At rest, asks Hermes: turns the antenna purple for a few minutes if a new result arrives, and turns it off if nothing is waiting or the sidecar is unreachable. */
    private fun pollHermes() {
        val desk = hermesDesk ?: return
        val idle = running.get() && VoiceHud.mode == "idle" && !VoiceHud.playing &&
            session.state == com.geeui.voice.session.Dialogue.Idle
        if (!idle) return
        val state = desk.state()
        val seen = when {
            state == null -> "injoignable"
            !state.enabled -> "désactivé"
            else -> "unread=${state.unread} running=${state.running}"
        }
        // One journal line per change (first poll included), not one every 20 s.
        if (seen != hermesSeen) {
            EventLog.add("hermes: $seen")
            hermesSeen = seen
        }
        val unread = state?.let { if (it.enabled) it.unread else 0 }
        if (state != null && unread != null && unread > hermesUnread) {
            VoiceHud.line = "Hermes : " + com.geeui.voice.session.HermesDesk.statusLine(state)
        }
        if (unread != null) hermesUnread = unread
        if (hermesLight.want(unread, System.currentTimeMillis())) {
            bus.antennaLight(true, HERMES_LIGHT)
            hermesLit = true
        } else if (hermesLit) {
            bus.antennaLight(false, 0)
            hermesLit = false
            EventLog.add("hermes: antenne éteinte")
        }
    }

    /** Makes a sidecar call for Hermes (create a task, read a result, ask for the status). */
    private fun hermesCall(method: String, path: String, json: String?, readMs: Int): com.geeui.voice.session.HermesHttp =
        try {
            val conn = URL(sidecar.trimEnd('/') + path).openConnection() as HttpURLConnection
            conn.connectTimeout = 2_000
            conn.readTimeout = readMs
            conn.requestMethod = method
            if (hermesToken.isNotBlank()) conn.setRequestProperty("X-Hermes-Token", hermesToken)
            if (json != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.outputStream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.use { String(it.readBytes(), Charsets.UTF_8) }
            conn.disconnect()
            com.geeui.voice.session.HermesHttp(code, body)
        } catch (_: Exception) {
            com.geeui.voice.session.HermesHttp(0, null)
        }

    private val running = AtomicBoolean(false)
    private val wavTestBusy = AtomicBoolean(false)
    private val wavTest = WavTestTurn(stt, session, timingChat, tts)
    private var thread: Thread? = null
    private val policy = com.geeui.voice.session.ListenPolicy(
        com.geeui.voice.session.ListenPolicy.parseMode(listenMode),
    ).also { it.setWakeSource(parseWakeSource(wakeWord)) }
    private val listenFaceId = DialogueFaces.parseId(listenFace, com.geeui.voice.bus.LISTEN_FACE)
    private val thinkFaceId = DialogueFaces.parseId(
        backendFace.ifBlank { thinkFace },
        com.geeui.voice.bus.BACKEND_FACE,
    )
    private val idleFaceList = com.geeui.voice.bus.IdleFaces.parseList(idleFaces)
    private val idleIntervalMs = com.geeui.voice.bus.IdleFaces.parseInterval(idleInterval)
    private var lastIdleRotateAt = 0L
    private var nextIdleDelayMs = 0L
    private var lastIdleRotated = ""
    private val wantMic = AtomicBoolean(false)
    private val micGate = Object()
    private val wantDobby = AtomicBoolean(false)
    private val dobbyLock = Object()
    @Volatile private var dobby: VoskDobbyWake? = null
    /** Energy gate in front of Vosk, setting dobby_gate ("auto" or a fixed RMS). Dobby thread only. */
    private val dobbyGate = com.geeui.voice.audio.NoiseGate.parse(dobbyGateSetting)
    private var statFrames = 0
    private var statFed = 0
    private var statAt = 0L
    /** When the last local wake fired, to log how long the conversation mic takes to open. */
    @Volatile private var wakeAt = 0L
    /** The pending wake is Hey Dobby (no Lex recording to wait for). */
    @Volatile private var localWake = false
    /** Loudest 20 ms frame since the conversation mic opened, and whether the VAD saw speech. */
    @Volatile private var hearPeak = 0
    @Volatile private var hearSpeech = false

    /** From time to time, notes in the log how much of the sound was actually given to the “Hey Dobby” recognizer. */
    private fun dobbyStats(rms: Double, fed: Boolean, now: Long = System.currentTimeMillis()) {
        statFrames++
        if (fed) statFed++
        if (statAt == 0L) statAt = now
        if (now - statAt < 300_000L) return
        EventLog.add("dobby stats fed=${statFed * 100 / statFrames.coerceAtLeast(1)}% floor=${dobbyGate.floor.toInt()} gate=${dobbyGate.gate} frames=$statFrames")
        statFrames = 0
        statFed = 0
        statAt = now
    }
    private var dobbyThread: Thread? = null
    private var dobbyInitThread: Thread? = null
    private val screenOn = ScreenOn(appContext)
    @Volatile private var lexPaused = false
    private val speechCb = SpeechCallbackBinder { command, data ->
        turns.execute { onLexSpeech(command, data) }
    }

    /** Starts the loop: log, faces, wake word, microphone, antenna watchdog, and brings RuxFace to the front if that mode is selected. */
    fun start() {
        if (!running.compareAndSet(false, true)) return
        if (turns.isShutdown) turns = newTurns()
        if (ticker.isShutdown) ticker = newTicker()
        EventLog.init(appContext)
        EventLog.add("loop start hirux=${policy.hiruxEnabled} dobby=${policy.dobbyEnabled} listen=$listenFaceId backend=$thinkFaceId")
        EventLog.add("affichage par-dessus les autres appli : " +
            if (android.provider.Settings.canDrawOverlays(appContext)) "autorisé (le retour de RuxFace devant peut aboutir)"
            else "non accordé (retour devant refusé par Android 11 depuis l'arrière-plan)")
        DialogueFaces.listen = listenFaceId
        DialogueFaces.think = thinkFaceId
        live.onUserText = {
            followUpArmed = false
            VoiceHud.clearFaceEvents()
            val who = stt.lastSpeakerName
            VoiceHud.heard = if (who.isBlank()) it else "$who : $it"
            VoiceHud.answer = ""
            VoiceHud.line = it
            setHudMode("think")
            EventLog.add("heard=$it")
            writeLastTurn()
        }
        live.onAnswer = {
            VoiceHud.answer = it
            VoiceHud.line = it
            setHudMode("talk")
            EventLog.add("answer=$it")
            writeLastTurn()
            // onAnswer runs after tts.speak() returned, i.e. after the last clip really ended.
            if (!session.awaitsAnswer()) armAfterReply(it)
        }
        live.onListen = {
            if (!hearSpeech) EventLog.add("speech start peak=$hearPeak")
            hearSpeech = true
            com.geeui.voice.bus.DialogueFaces.awaitingMic = false
            setHudMode("hear")
        }
        live.onThink = { setHudMode("think") }
        live.onIdle = {
            setHudMode("idle")
            policy.onTurnEnded()
        }
        live.allowBargeIn = {
            !wavTestBusy.get() && !VoiceHud.playing &&
                System.currentTimeMillis() >= VoiceHud.hearAfter &&
                !RuxFaceLink.sfx.muted(System.currentTimeMillis()) &&   // sfxUntil: ignore the shutter click
                VoiceHud.mode != "think" && VoiceHud.mode != "talk"
        }
        live.worker = { job -> turns.execute(job) }
        if (initiative && sidecar.isNotBlank()) {
            // Same single worker as the turns: an initiative never overlaps a conversation.
            ticker.scheduleWithFixedDelay({ turns.execute { poller.poll() } }, 15, 15, java.util.concurrent.TimeUnit.SECONDS)
        }
        if (hermesDesk != null) {
            ticker.scheduleWithFixedDelay({ turns.execute { pollHermes() } }, 20, 20, java.util.concurrent.TimeUnit.SECONDS)
        }
        // Antenna watchdog: whatever lit it (light tag, Hermes), at rest it goes off after a few minutes.
        ticker.scheduleWithFixedDelay({ turns.execute { lightWatchdog() } }, 10, 10, java.util.concurrent.TimeUnit.SECONDS)
        scheduleLoopTick(500)
        // RuxFace backend: the dialogue face goes to RuxFace (every 100 ms, only when it changes)
        ticker.scheduleWithFixedDelay({ ruxFaceTick() }, 0, 100, java.util.concurrent.TimeUnit.MILLISECONDS)
        // Windowed eye contact (3-4 Hz on NPU): active only during dialogue, camera closed at rest.
        if (faces != null) {
            if (gazeWorker.isShutdown) {
                gazeWorker = Executors.newSingleThreadExecutor { r -> Thread(r, "geeui-gaze").apply { isDaemon = true } }
            }
            ticker.scheduleWithFixedDelay({ gazeTick() }, 800, 600, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
        if (RuxFaceLink.active(appContext) && !VoiceHud.debugScreen) RuxFaceLink.front(appContext, force = true)
        hookLexWake()
        prepareDobby()
        thread = Thread({
            // Resolve models in the background with short /models timeouts so
            // the conversation mic can open as soon as the user is heard.
            Thread({
                val used = try {
                    client.resolveStt()
                } catch (_: Exception) {
                    "Whisper-Small"
                }
                val llm = try {
                    client.resolveChat().ifBlank { "aucun" }
                } catch (_: Exception) {
                    "aucun"
                }
                val voice = try {
                    client.resolveTts().ifBlank { "aucun" }
                } catch (_: Exception) {
                    "aucun"
                }
                if (running.get()) {
                    VoiceHud.line = "stt $used · llm $llm · tts $voice"
                    if (sidecar.isNotBlank()) pingSidecar(sidecar)
                }
            }, "geeui-models").start()
            val rate = 16_000
            val frame = 320
            val min = AudioRecord.getMinBufferSize(
                rate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            if (min <= 0) {
                VoiceHud.line = "micro refusé (taux 16 kHz)"
                VoiceHud.mic = false
                return@Thread
            }
            val buf = ShortArray(frame)
            while (running.get()) {
                if (!wantMic.get()) {
                    VoiceHud.mic = false
                    VoiceHud.level = 0f
                    resumeLexIfPaused()
                    synchronized(micGate) {
                        while (running.get() && !wantMic.get()) {
                            try {
                                micGate.wait(200)
                            } catch (_: InterruptedException) {
                                break
                            }
                        }
                    }
                    continue
                }
                // MIC / VOICE_RECOGNITION / UNPROCESSED are silenced on
                // Android 11 while Lex keeps its privileged 32 kHz
                // VOICE_RECOGNITION session (uid 1000). That session is not
                // closed by stop_audio_service on this firmware.
                // VOICE_COMMUNICATION stays unsilenced and carries signal.
                val rec = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    rate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    min.coerceAtLeast(frame * 4),
                )
                if (rec.state != AudioRecord.STATE_INITIALIZED) {
                    VoiceHud.line = "micro non initialisé (permission ou déjà pris)"
                    VoiceHud.mic = false
                    rec.release()
                    // Retry after a short wait: Lex may still be releasing the device.
                    synchronized(micGate) {
                        try {
                            micGate.wait(400)
                        } catch (_: InterruptedException) {
                        }
                    }
                    continue
                }
                try {
                    rec.startRecording()
                    VoiceHud.mic = true
                    hearPeak = 0
                    hearSpeech = false
                    val since = wakeAt
                    EventLog.add("mic open" + if (since > 0L) " +${System.currentTimeMillis() - since} ms après le réveil" else "")
                    wakeAt = 0L
                    policy.beginPostWakeTrim()
                    try {
                        val am = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                        MicProbe.logClientState("rec start session=${rec.audioSessionId}", am, rec.audioSessionId)
                    } catch (e: Exception) {
                        Log.w(TEST_TAG, "rec silenced check failed", e)
                    }
                    while (running.get() && wantMic.get()) {
                        val n = rec.read(buf, 0, frame)
                        if (n == frame) {
                            VoiceHud.level = levelOf(buf)
                            val r = (VoiceHud.level * 4000f).toInt()
                            if (r > hearPeak) hearPeak = r
                            if (!policy.shouldDropFrame()) {
                                markListenReady()
                                live.onFrame(buf.copyOf())
                            }
                        }
                    }
                } finally {
                    try {
                        rec.stop()
                    } catch (_: IllegalStateException) {
                    }
                    rec.release()
                    VoiceHud.mic = false
                    VoiceHud.level = 0f
                    if (!wantMic.get()) resumeLexIfPaused()
                }
            }
        }, "geeui-voice").also { it.start() }
        applyMic()
    }

    /** Stops everything cleanly: microphone, recognizer, antenna light, and detaches from the robot service. */
    fun stop() {
        running.set(false)
        wantMic.set(false)
        synchronized(micGate) { micGate.notifyAll() }
        wantDobby.set(false)
        synchronized(dobbyLock) { dobbyLock.notifyAll() }
        ticker.shutdownNow()
        gazeWorker.shutdownNow()
        faces?.releaseCamera()
        turns.shutdownNow()
        try {
            turns.awaitTermination(500, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        tts.stop()
        if (com.geeui.voice.bus.AntennaLight.guard.onSince > 0L) {
            try { bus.antennaLight(false, 0) } catch (_: Exception) {}
        }
        VoiceHud.mode = "idle"
        thread?.join(500)
        dobbyInitThread?.interrupt()
        dobbyInitThread?.join(800)
        dobbyInitThread = null
        dobbyThread?.join(800)
        dobbyThread = null
        synchronized(dobbyLock) {
            dobby?.close()
            dobby = null
        }
        resumeLexIfPaused()
        (bus as? AidlBus)?.close()
        screenOn.release()
        faces?.close()
    }

    /** Schedules the next regular check (give the microphone back at rest, rotate faces, keep the screen in front). At rest, this is done less often. */
    private fun scheduleLoopTick(delayMs: Long) {
        if (!running.get() || ticker.isShutdown) return
        ticker.schedule({
            if (!running.get() || ticker.isShutdown || turns.isShutdown) return@schedule
            turns.execute {
                if (!running.get()) return@execute
                val busy = wavTestBusy.get() || VoiceHud.playing ||
                    session.state != com.geeui.voice.session.Dialogue.Idle
                if (com.geeui.voice.bus.DialogueFaces.awaitingMic &&
                    System.currentTimeMillis() - attentionAt > ATTENTION_MAX_MS
                ) {
                    markListenReady(" (garde-fou : micro pas prêt)")
                }
                if (!busy && !followUpArmed && session.awaitsAnswer()) armFollowUp()
                if (policy.onTick(busy = busy)) {
                    if (VoiceHud.mode == "hear" && !hearSpeech) {
                        EventLog.add("hear timeout: no speech, peak=$hearPeak vad=${vadThreshold}")
                    }
                    setHudMode("idle")
                    VoiceHud.line = restLabel()
                    Log.i(TEST_TAG, "mic yielded after idle")
                }
                maybeRotateIdle()
                keepHudInFront()
                applyMic()
                val idle = !busy && VoiceHud.mode == "idle"
                scheduleLoopTick(if (idle) 2_000L else 500L)
            }
        }, delayMs, TimeUnit.MILLISECONDS)
    }

    /** Subscribes to the original service’s “Hi RUX” wake, if that wake word is allowed. */
    private fun hookLexWake() {
        val aidl = bus as? AidlBus ?: run {
            policy.onCallbackAvailable(false)
            return
        }
        aidl.onConnected = {
            turns.execute { finishHook(aidl) }
        }
        if (aidl.connected()) {
            turns.execute { finishHook(aidl) }
        } else {
            ticker.schedule({
                turns.execute {
                    if (!policy.resolved) {
                        policy.onCallbackAvailable(false)
                        val fallback = if (policy.useWake) "Hey Dobby still on" else "fallback continuous"
                        Log.i(TEST_TAG, "registerSpeechCallback timed out, $fallback")
                        if (policy.useWake) VoiceHud.line = restLabel()
                        applyMic()
                    }
                }
            }, 3, java.util.concurrent.TimeUnit.SECONDS)
        }
    }

    /** Finishes the wake subscription once the robot service is reachable. */
    private fun finishHook(aidl: AidlBus) {
        if (policy.resolved && policy.callbackAvailable) return
        val ok = aidl.registerSpeechCallback(speechCb)
        Log.i(TEST_TAG, "registerSpeechCallback=$ok")
        policy.onCallbackAvailable(ok)
        if (ok && policy.useWake) {
            VoiceHud.line = restLabel()
        } else if (!ok && policy.useWake) {
            VoiceHud.line = restLabel()
            Log.i(TEST_TAG, "Lex hook failed, Hey Dobby still on")
        }
        applyMic()
    }

    /** Handles an event from the original service: a real “Hi RUX” opens listening, the rest is ignored. */
    private fun onLexSpeech(command: String, data: String) {
        if (command.equals("wakeup_status", ignoreCase = true)) wakeAt = System.currentTimeMillis()
        Log.i(TEST_TAG, "LtpSpeech $command $data")
        val related = command.equals("wakeup_status", ignoreCase = true) ||
            command.equals("wakeup_doa", ignoreCase = true)
        if (!related) return
        val verdict = policy.considerWake(command, data)
        if (verdict.accepted) {
            EventLog.add("wake accepted(hirux: $command $data) hud=${VoiceHud.visible}")
        } else {
            EventLog.add("wake ignored(hirux ${verdict.reason}: $command $data)")
            return
        }
        VoiceHud.line = "Hi RUX"
        lookForFace()
        beginAttention()
        setHudMode("hear")
        screenOn.turnOn()
        (bus as? AidlBus)?.exitDarkScreen()
        applyMic()
    }

    /** Opens or closes the conversation microphone, depending on whether we should hold it or give it back. */
    private fun applyMic() {
        val hold = policy.shouldHoldMic()
        if (hold == wantMic.get()) {
            refreshDobby()
            return
        }
        if (hold) {
            // Stop the rest-time Dobby recorder before opening the conversation mic.
            wantDobby.set(false)
            synchronized(dobbyLock) { dobbyLock.notifyAll() }
            (bus as? AidlBus)?.pauseLexAudio()
            lexPaused = true
            // Hi RUX: Lex is still recording its own question, give it time to let go.
            // Hey Dobby: Lex is not recording, and every 100 ms here is the start of the
            // user's question lost (« Bonjour, » cut when the question follows the wake).
            try {
                Thread.sleep(if (localWake) 100L else 400L)
            } catch (_: InterruptedException) {
            }
            localWake = false
            wantMic.set(true)
            synchronized(micGate) { micGate.notifyAll() }
        } else {
            wantMic.set(false)
            synchronized(micGate) { micGate.notifyAll() }
        }
        refreshDobby()
    }

    /** Puts the screen in a mode (listen, wait, rest) and requests the matching face. */
    private fun setHudMode(mode: String) {
        val leavingIdle = VoiceHud.mode == "idle" && mode != "idle"
        VoiceHud.mode = mode
        if (mode == "idle") {
            lastIdleRotateAt = System.currentTimeMillis()
            nextIdleDelayMs = com.geeui.voice.bus.IdleFaces.nextDelayMs(idleIntervalMs)
            lastIdleRotated = ""
        } else if (leavingIdle) {
            lastIdleRotateAt = 0L
            hearPeak = 0
            hearSpeech = false
        }
        if (mode != "hear") com.geeui.voice.bus.DialogueFaces.awaitingMic = false
        val face = when (mode) {
            "hear" -> if (com.geeui.voice.bus.DialogueFaces.awaitingMic) {
                com.geeui.voice.bus.DialogueFaces.attention
            } else listenFaceId
            "think" -> thinkFaceId
            "idle" -> com.geeui.voice.bus.RestFace.current
            else -> null
        }
        if (face != null) {
            bus.showFace(face)
            EventLog.add("face $mode $face hud=${VoiceHud.visible}")
        } else {
            EventLog.add("mode $mode hud=${VoiceHud.visible}")
        }
    }

    /** At rest, turns the antenna off if it has been on too long, whatever the origin of the light. */
    private fun lightWatchdog() {
        try {
            if (!running.get() || VoiceHud.playing || VoiceHud.mode != "idle") return
            if (session.state != com.geeui.voice.session.Dialogue.Idle) return
            val guard = com.geeui.voice.bus.AntennaLight.guard
            if (!guard.expired(System.currentTimeMillis())) return
            bus.antennaLight(false, 0)
            hermesLit = false
            EventLog.add("antenne éteinte : allumée depuis plus de ${com.geeui.voice.bus.LightGuard.MAX_ON_MS / 60_000} min au repos")
        } catch (e: Exception) {
            Log.w(TEST_TAG, "light watchdog: $e")
        }
    }

    private val faceDirector = com.geeui.voice.bus.FaceDirector()

    /** In RuxFace mode, regularly sends the face that matches the current step (only if it has changed, plus a reminder from time to time). */
    /** Runs one YuNet gaze tick during active dialogue only; closes the camera as soon as idle. */
    private fun gazeTick() {
        val rec = faces ?: return
        val inDialogue = running.get() && RuxFaceLink.active(appContext) &&
            (VoiceHud.mode in setOf("hear", "think", "talk") || VoiceHud.playing)
        if (!inDialogue) {
            if (gazeWasActive) {
                gazeWasActive = false
                gazeTracker.reset()
                gazeWorker.execute { rec.releaseCamera() }
            }
            return
        }
        gazeWasActive = true
        if (!gazeBusy.compareAndSet(false, true)) return
        gazeWorker.execute {
            try {
                val found = rec.detectGazeTarget() ?: return@execute
                val (box, w, h) = found
                val pt = gazeTracker.update(box, w, h, android.os.SystemClock.elapsedRealtime()) ?: return@execute
                RuxFaceLink.gaze(appContext, pt.gx, pt.gy)
            } catch (_: Exception) {
            } finally {
                gazeBusy.set(false)
            }
        }
    }

    private fun ruxFaceTick() {
        try {
            if (!running.get() || !RuxFaceLink.active(appContext)) return
            val face = faceDirector.next(
                VoiceHud.mode, VoiceHud.playing, VoiceHud.face,
                com.geeui.voice.bus.RestFace.current, System.currentTimeMillis(),
            )
            RuxFaceLink.face(appContext, face)
        } catch (e: Exception) {
            // never let the scheduled task die
            Log.w(TEST_TAG, "ruxface tick: $e")
        }
    }

    private var lastFrontAt = 0L
    /** RuxFace backend: extra front() calls in the current turn (reset when the robot is idle). */
    private var ruxFrontsThisTurn = 0

    /** During a turn, brings the face screen to the front if it has been covered (another app, the desktop, and so on). At most every 1.5 s. */
    private fun keepHudInFront(now: Long = System.currentTimeMillis()) {
        if (!running.get() || VoiceHud.visible) return
        if (VoiceHud.mode == "idle" && !VoiceHud.playing) ruxFrontsThisTurn = 0
        val inTurn = VoiceHud.mode in setOf("hear", "think", "talk") || VoiceHud.playing
        if (!inTurn) return
        if (now - lastFrontAt < 1_500L) return
        if (RuxFaceLink.active(appContext)) {
            // RuxFace is the face, not a hidden VoiceActivity: « not visible » is normal. Every
            // front() re-sends the preset and restarted its animation every 4-5 s during a turn.
            // The wake already brings it up (ScreenOn.turnOn); one more try per turn, for when
            // Lex opens its own screen just after the wake.
            if (ruxFrontsThisTurn >= 1 || now - attentionAt < 2_500L) return
            ruxFrontsThisTurn++
        }
        lastFrontAt = now
        EventLog.add("hud covered during ${VoiceHud.mode}: bring to front")
        screenOn.bringToFront()
    }

    /** If the calm-face rotation is on, changes one from time to time, only when truly at rest. */
    private fun maybeRotateIdle(now: Long = System.currentTimeMillis()) {
        if (idleFaceList.isEmpty()) return
        if (!running.get()) return
        if (VoiceHud.mode != "idle" || VoiceHud.playing || wavTestBusy.get()) return
        if (session.state != com.geeui.voice.session.Dialogue.Idle) return
        if (!com.geeui.voice.bus.RestFace.isCalm()) return
        if (!screenOn.isInteractive()) return
        if (lastIdleRotateAt == 0L) {
            lastIdleRotateAt = now
            nextIdleDelayMs = com.geeui.voice.bus.IdleFaces.nextDelayMs(idleIntervalMs)
            return
        }
        if (now - lastIdleRotateAt < nextIdleDelayMs) return
        val next = com.geeui.voice.bus.IdleFaces.next(lastIdleRotated, idleFaceList)
        lastIdleRotated = next
        lastIdleRotateAt = now
        nextIdleDelayMs = com.geeui.voice.bus.IdleFaces.nextDelayMs(idleIntervalMs)
        bus.showFace(next)
        EventLog.add("face idle $next")
    }

    /** Short text shown at rest (idle, or a diagnostic hint). */
    private fun restLabel(): String {
        val bits = buildList {
            if (policy.hiruxEnabled) add("Hi RUX")
            if (policy.dobbyEnabled) add("Hey Dobby")
        }
        return if (bits.isEmpty()) "repos" else "repos (${bits.joinToString(" / ")})"
    }

    /** Starts or stops local “Hey Dobby” listening according to the current setting. */
    private fun refreshDobby() {
        val listen = running.get() && policy.dobbyEnabled && !wantMic.get() && dobby != null
        wantDobby.set(listen)
        synchronized(dobbyLock) { dobbyLock.notifyAll() }
    }

    /** Prepares the “Hey Dobby” model and listening thread, in the background the first time. */
    private fun prepareDobby() {
        if (!policy.dobbyEnabled) return
        dobbyInitThread = Thread({
            val dir = try {
                VoskModelStore.ensure(appContext) { !running.get() }
            } catch (e: Exception) {
                Log.w(TEST_TAG, "vosk model ensure failed", e)
                null
            }
            if (!running.get()) return@Thread
            if (dir == null) {
                Log.w(
                    TEST_TAG,
                    "vosk model missing; Hey Dobby off. " +
                        "adb push the folder to /data/local/tmp/geeui/${VoskModelStore.MODEL_NAME}",
                )
                VoiceHud.line = "Hey Dobby : modèle manquant"
                return@Thread
            }
            try {
                val wake = VoskDobbyWake(dir)
                synchronized(dobbyLock) {
                    if (!running.get()) {
                        wake.close()
                    } else {
                        dobby = wake
                        refreshDobby()
                    }
                }
            } catch (e: Exception) {
                Log.w(TEST_TAG, "vosk init failed", e)
                VoiceHud.line = "Hey Dobby : modèle illisible"
            }
        }, "geeui-dobby-init").also { it.start() }
        dobbyThread = Thread({
            val rate = 16_000
            val frame = 1_600 // 100 ms, keeps CPU low
            val min = AudioRecord.getMinBufferSize(
                rate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            val bytes = ByteArray(frame * 2)
            val shorts = ShortArray(frame)
            while (running.get()) {
                if (!wantDobby.get()) {
                    try {
                        dobby?.flush()
                    } catch (_: Exception) {
                    }
                    synchronized(dobbyLock) {
                        while (running.get() && !wantDobby.get()) {
                            try {
                                dobbyLock.wait(200)
                            } catch (_: InterruptedException) {
                                break
                            }
                        }
                    }
                    continue
                }
                if (min <= 0) {
                    synchronized(dobbyLock) {
                        try { dobbyLock.wait(1_000) } catch (_: InterruptedException) {}
                    }
                    continue
                }
                val rec = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    rate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    min.coerceAtLeast(frame * 4),
                )
                if (rec.state != AudioRecord.STATE_INITIALIZED) {
                    rec.release()
                    synchronized(dobbyLock) {
                        try { dobbyLock.wait(800) } catch (_: InterruptedException) {}
                    }
                    continue
                }
                try {
                    rec.startRecording()
                    Log.i(TEST_TAG, "dobby listen start session=${rec.audioSessionId}")
                    val engine = dobby ?: break
                    var quiet = DOBBY_HANG_FRAMES + 1
                    var inUtterance = false
                    var peak = 0.0
                    while (running.get() && wantDobby.get()) {
                        val n = rec.read(shorts, 0, frame)
                        if (n <= 0) continue
                        var energy = 0L
                        for (i in 0 until n) {
                            val s = shorts[i].toInt()
                            energy += s * s
                        }
                        val rms = kotlin.math.sqrt(energy.toDouble() / n)
                        val open = dobbyGate.pass(rms)
                        dobbyStats(rms, open)
                        // Skip long silence so Vosk is not woken on every frame, but keep
                        // feeding a short tail after speech: without that tail Vosk never
                        // sees the end of « Hey Dobby » in a quiet room, and the wake only
                        // fires on the next noise (often the user repeating it).
                        if (open) {
                            quiet = 0
                            if (!inUtterance) peak = 0.0
                            inUtterance = true
                            if (rms > peak) peak = rms
                        } else {
                            quiet++
                            if (quiet > DOBBY_HANG_FRAMES) {
                                if (inUtterance) {
                                    inUtterance = false
                                    val tail = try {
                                        engine.flush()
                                    } catch (e: Exception) {
                                        Log.w(TEST_TAG, "vosk flush failed", e)
                                        null
                                    }
                                    if (tail != null) {
                                        EventLog.add("dobby peak=${peak.toInt()} gate=${dobbyGate.gate} floor=${dobbyGate.floor.toInt()}")
                                        wakeAt = System.currentTimeMillis()
                                        wantDobby.set(false)
                                        turns.execute { onDobbyWake(tail) }
                                        break
                                    }
                                }
                                continue
                            }
                        }
                        for (i in 0 until n) {
                            val s = shorts[i].toInt()
                            bytes[i * 2] = s.toByte()
                            bytes[i * 2 + 1] = (s shr 8).toByte()
                        }
                        val verdict = try {
                            engine.accept(bytes, n * 2)
                        } catch (e: Exception) {
                            Log.w(TEST_TAG, "vosk accept failed", e)
                            null
                        } ?: continue
                        EventLog.add("dobby peak=${peak.toInt()} gate=${dobbyGate.gate} floor=${dobbyGate.floor.toInt()}")
                        wakeAt = System.currentTimeMillis()
                        wantDobby.set(false)
                        turns.execute { onDobbyWake(verdict) }
                        break
                    }
                } finally {
                    try {
                        rec.stop()
                    } catch (_: IllegalStateException) {
                    }
                    rec.release()
                    try {
                        dobby?.flush()
                    } catch (_: Exception) {
                    }
                }
            }
        }, "geeui-dobby").also { it.start() }
    }

    /** Reacts to an accepted “Hey Dobby”: takes the microphone and switches to listening. */
    private fun onDobbyWake(verdict: DobbyPhrase.Verdict) {
        val decision = policy.acceptLocalWake()
        if (!decision.accepted) {
            EventLog.add("wake ignored(${decision.reason}) dobby=${verdict.phrase}")
            return
        }
        EventLog.add("wake accepted(dobby: ${verdict.phrase}) hud=${VoiceHud.visible}")
        localWake = true
        VoiceHud.line = "Hey Dobby"
        lookForFace()
        beginAttention()
        setHudMode("hear")
        screenOn.turnOn()
        (bus as? AidlBus)?.exitDarkScreen()
        applyMic()
    }

    @Volatile private var attentionAt = 0L

    /** True once the mic has been kept open for the answer to the current question of ours. */
    @Volatile private var followUpArmed = false
    private val followUpListenMs = com.geeui.voice.session.FollowUpListen.parseMs(followUpListen)

    /**
     * The robot asked something (« comment tu t'appelles ? ») and finished speaking. The mic deadline
     * counted from the wake, so a long turn closed the mic right after the question and the answer
     * was never heard (needed a new « Hey Dobby »). Keep the mic [ListenPolicy.DEFAULT_IDLE_MS]
     * from now and show the listen face: it is the user's turn.
     */
    /**
     * After any reply (setting follow_up_listen, default 8 s): the mic deadline counted from the
     * wake, so a turn longer than 12 s gave the mic back to Lex as soon as the reply ended, and
     * even a short turn left only the remainder. Keep the mic [followUpListenMs] from the real end
     * of speech and show the listen face: the user can answer without « Hey Dobby ».
     */
    private fun armAfterReply(answer: String) {
        if (followUpListenMs <= 0L || !policy.useWake) return
        val kept = policy.holdingMic
        if (!policy.keepAfterReply(followUpListenMs)) return
        followUpArmed = true
        hearSpeech = false
        hearPeak = 0
        setHudMode("hear")
        // The mic may already have been given back to Lex: take it again now, not at the next tick.
        if (!kept) applyMic()
        val kind = if (com.geeui.voice.session.FollowUpListen.endsWithQuestion(answer)) "question" else "réponse"
        EventLog.add("$kind finie : micro gardé ${followUpListenMs} ms" + if (kept) "" else " (repris à Lex)")
    }

    private fun armFollowUp() {
        followUpArmed = true
        policy.onTurnEnded()
        session.answerWindowOpened()
        hearSpeech = false
        hearPeak = 0
        setHudMode("hear")
        EventLog.add("question posée : micro gardé ${policy.idleTimeoutMs} ms pour la réponse")
    }

    /**
     * Wake word heard: show the « I heard you » face now; the listen face comes only once the
     * recorder delivers audio ([markListenReady]). Nothing to wait for if the mic is already open.
     */
    private fun beginAttention() {
        attentionAt = System.currentTimeMillis()
        com.geeui.voice.bus.DialogueFaces.awaitingMic = !VoiceHud.mic
    }

    /** First frame really sent to the VAD (after the post-wake trim): switch to the listen face. */
    private fun markListenReady(reason: String = "") {
        if (!com.geeui.voice.bus.DialogueFaces.awaitingMic) return
        com.geeui.voice.bus.DialogueFaces.awaitingMic = false
        val since = if (attentionAt > 0L) System.currentTimeMillis() - attentionAt else -1L
        EventLog.add("écoute prête +$since ms après le réveil$reason")
        if (VoiceHud.mode == "hear") setHudMode("hear")
    }

    /** Wake accepted: one look at the camera in the background (face recognition on). */
    private fun lookForFace() {
        val recognizer = faces ?: return
        recognizer.onWake { result ->
            EventLog.add(result.summary())
            result.timing?.let { EventLog.add(it.summary()) }
            VoiceHud.diag = result.summary()
        }
    }

    /** adb (debug APK): enroll the person in front of the camera under [name]. */
    fun debugFaceEnroll(name: String): String =
        faces?.enroll(name) ?: "reconnaissance des visages désactivée (face_recog=off)"

    fun debugFaceForget(name: String): String = when {
        faces == null -> "reconnaissance des visages désactivée (face_recog=off)"
        faces.forget(name) -> "$name oublié"
        else -> "$name inconnu"
    }

    fun debugFaceList(): String = faces?.store?.names?.joinToString { "$it (${faces.store.count(it)})" }
        ?: "reconnaissance des visages désactivée (face_recog=off)"

    /** adb (debug APK): one recognition now, as at wake time, without the greeting. */
    fun debugFaceLook(): String = faces?.lookNow()?.let { r -> r.summary() + (r.timing?.let { " ; " + it.summary() } ?: "") }
        ?: "reconnaissance des visages désactivée (face_recog=off)"

    /** Gives the microphone back to the original service if we had asked it to release it. */
    private fun resumeLexIfPaused() {
        if (!lexPaused) return
        policy.onLexResumed()
        (bus as? AidlBus)?.resumeLexAudio()
        lexPaused = false
    }

    /** Vérifie GET /health sur le sidecar et n'active CosyVoice que si cosyvoice_enabled=true. */
    private fun pingSidecar(base: String) {
        val (code, body) = httpGetCode(base.trimEnd('/') + "/health", 800, 800)
        val health = SidecarEndpoint.parseHealth(code, body)
        val now = System.currentTimeMillis()
        if (health.ok) {
            sidecarOk.set(now)
            if (health.cosyVoiceEnabled) cosyOk.set(now) else cosyOk.set(0)
        } else {
            sidecarOk.set(0)
            cosyOk.set(0)
        }
    }

    /** Starts a microphone probe and writes the result into the requested folder. */
    fun enqueueMicProbe(outDir: File) {
        outDir.mkdirs()
        File(outDir, "status.txt").writeText("running\n")
        turns.execute {
            try {
                MicProbe.run(appContext, bus as? AidlBus, outDir)
            } catch (e: Exception) {
                Log.e(TEST_TAG, "TEST_MIC failed", e)
                val status = File(outDir, "status.txt")
                status.writeText("error\n")
                MicProbe.publish(status)
            }
        }
    }

    /** Shows a test face, requested by the test command. */
    fun debugShowFace(faceId: String) {
        val id = com.geeui.voice.bus.DialogueFaces.parseId(faceId, "")
        if (id.isEmpty()) {
            Log.w(TEST_TAG, "TEST_FACE id refusé: $faceId")
            return
        }
        bus.showFace(id)
        EventLog.add("face test $id hud=${VoiceHud.visible}")
    }

    /** Starts a test turn from a sound file, and writes the report when it is finished. */
    fun enqueueWavTest(path: String, outDir: File) {
        outDir.mkdirs()
        val running = File(outDir, "status.txt")
        running.writeText("running\n")
        publishForAdb(running)
        turns.execute {
            val result = try {
                runWavTest(path, outDir)
            } catch (e: Exception) {
                WavTestResult.fail(path, e.message ?: e.javaClass.simpleName)
            }
            try {
                val resultFile = File(outDir, "result.json")
                resultFile.writeText(result.toJson())
                publishForAdb(resultFile)
                val statusFile = File(outDir, "status.txt")
                statusFile.writeText(if (result.ok) "done\n" else "error\n")
                publishForAdb(statusFile)
                outDir.listFiles()?.forEach { f ->
                    if (f.isFile && f.name.startsWith("tts.")) publishForAdb(f)
                }
            } catch (e: Exception) {
                Log.e(TEST_TAG, "write result", e)
            }
        }
    }

    /** Runs the test turn (transcription, chat, speech). While waiting, the waiting face is shown, as in a real turn. */
    fun runWavTest(path: String, outDir: File): WavTestResult {
        if (!com.geeui.voice.session.WavTestAccess.allowedPath(path)) {
            return WavTestResult.fail(path, "chemin refusé")
        }
        val file = File(path)
        if (!file.isFile) return WavTestResult.fail(path, "fichier introuvable")
        val bytes = try {
            file.readBytes()
        } catch (e: Exception) {
            return WavTestResult.fail(path, "lecture: ${e.message ?: e.javaClass.simpleName}")
        }
        wavTestBusy.set(true)
        return try {
            VoiceHud.clearFaceEvents()
            // Same face path as a spoken turn: waiting face while STT + chat run.
            if (VoiceHud.mode == "idle") setHudMode("think")
            val result = wavTest.run(bytes, path,
                face = { VoiceHud.faceDuringSpeech().ifBlank { VoiceHud.face } },
                faces = { VoiceHud.faceEvents.toList() },
                audio = {
                    com.geeui.voice.session.WavTestAudio(
                        emotion = stt.lastAudioEmotion.ifBlank { stt.lastAudioAffect.emotion.name.lowercase() },
                        confidence = stt.lastAudioConfidence.takeIf { it > 0.0 }
                            ?: stt.lastAudioAffect.confidence.toDouble(),
                        raw = stt.lastAudioEmotionRaw,
                        rawConfidence = stt.lastAudioRawConfidence,
                    )
                },
            )
            val clip = copyLastTts(outDir)
            result.copy(ttsFile = clip)
        } finally {
            if (VoiceHud.mode == "think" || (VoiceHud.mode == "talk" && !VoiceHud.playing)) setHudMode("idle")
            wavTestBusy.set(false)
        }
    }


    /** Makes a result file readable from the computer (on Android 11, app files are otherwise private) and copies a version into a temporary folder. */
    private fun publishForAdb(file: File) {
        try {
            file.setReadable(true, false)
            file.setWritable(true, false)
        } catch (_: Exception) {
        }
        try {
            val mirror = File("/data/local/tmp/geeui")
            if (mirror.isDirectory || mirror.mkdirs()) {
                val dest = File(mirror, file.name)
                file.copyTo(dest, overwrite = true)
                dest.setReadable(true, false)
                dest.setWritable(true, false)
            }
        } catch (_: Exception) {
        }
    }

    /** Copies the last sound the robot said into the test folder, so it can be listened to later. */
    private fun copyLastTts(outDir: File): String {
        val src = listOf("tts.mp3", "tts.wav", "tts.ogg", "tts.flac")
            .map { File(cacheDir, it) }
            .filter { it.isFile }
            .maxByOrNull { it.lastModified() } ?: return ""
        outDir.mkdirs()
        val dest = File(outDir, src.name)
        src.copyTo(dest, overwrite = true)
        return dest.absolutePath
    }

    /** Writes a summary of the last turn (heard, reply) into a small file. */
    private fun writeLastTurn() {
        val dir = appContext.getExternalFilesDir("voicetest") ?: return
        try {
            dir.mkdirs()
            val last = File(dir, "last-turn.json")
            val facesJson = VoiceHud.faceEvents.joinToString(",", "[", "]") { it.toJson() }
            last.writeText(
                "{" +
                    "\"heard\":${jsonStr(VoiceHud.heard)}," +
                    "\"answer\":${jsonStr(VoiceHud.answer)}," +
                    "\"face\":${jsonStr(VoiceHud.face)}," +
                    "\"face_during_speech\":${jsonStr(VoiceHud.faceDuringSpeech())}," +
                    "\"faces\":$facesJson," +
                    "\"line\":${jsonStr(VoiceHud.line)}," +
                    "\"mode\":${jsonStr(VoiceHud.mode)}," +
                    "\"audio_emotion\":${jsonStr(stt.lastAudioEmotion.ifBlank { stt.lastAudioAffect.emotion.name.lowercase() })}," +
                    "\"audio_confidence\":${stt.lastAudioConfidence.takeIf { it > 0.0 } ?: stt.lastAudioAffect.confidence.toDouble()}," +
                    "\"audio_emotion_raw\":${jsonStr(stt.lastAudioEmotionRaw)}," +
                    "\"audio_emotion_raw_confidence\":${stt.lastAudioRawConfidence}" +
                    "}\n",
            )
            publishForAdb(last)
        } catch (_: Exception) {
        }
    }

    /** Puts a text in quotes for a result file. */
    private fun jsonStr(value: String): String = buildString {
        append('"')
        for (c in value) when (c) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            else -> append(c)
        }
        append('"')
    }

    companion object {
        private const val TEST_TAG = "GeeUIVoiceTest"
        /** Mean amplitude under which a 100 ms frame counts as silence for the Dobby listener. */
        private const val DOBBY_GATE_RMS = 50L
        /** Silent frames still fed to Vosk after speech (5 × 100 ms), then the phrase is flushed. */
        private const val DOBBY_HANG_FRAMES = 5
        /** Longest wait for the recorder before the listen face shows anyway. */
        private const val ATTENTION_MAX_MS = 3_000L
        private const val PENDING_MISSING_BACKOFF_MS = 10 * 60_000L
        /** Antenna colour while a Hermes result waits (PURPLE). */
        private val HERMES_LIGHT = com.geeui.voice.bus.lightId("PURPLE") ?: 7
    }
}

/** Creates the thread that runs turns (transcription, chat) without blocking the microphone. */
private fun newTurns(): ExecutorService =
    Executors.newSingleThreadExecutor { r -> Thread(r, "geeui-turns") }

/** Creates the thread for regular checks (microphone, faces, light). */
private fun newTicker(): ScheduledExecutorService =
    Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "geeui-ticker") }

/** Makes a simple request and returns the text, or nothing on error. */
internal fun httpGet(url: String): String? = httpGetCode(url).second

/** Like httpGet, but also returns the response code. */
internal fun httpGetCode(url: String, connectMs: Int = 2_000, readMs: Int = 5_000): Pair<Int, String?> {
    var conn: HttpURLConnection? = null
    return try {
        conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = connectMs
        conn.readTimeout = readMs
        val code = conn.responseCode
        if (code in 200..299) {
            code to conn.inputStream.use { String(it.readBytes(), Charsets.UTF_8) }
        } else {
            try {
                conn.errorStream?.use { it.readBytes() }
            } catch (_: Exception) {
            }
            code to null
        }
    } catch (_: Exception) {
        0 to null
    } finally {
        conn?.disconnect()
    }
}

/** Sends a small JSON message (for example to confirm an initiative). */
internal fun httpPostJson(url: String, body: String) {
    try {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 2_000
        conn.readTimeout = 5_000
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        try {
            (if (code in 200..299) conn.inputStream else conn.errorStream)?.use { it.readBytes() }
        } catch (_: Exception) {
        }
        conn.disconnect()
    } catch (_: Exception) {
    }
}

/** Asks the expressive voice for a sound. */
internal fun postCosy(base: String, model: String, text: String, emotion: String): ByteArray =
    postSpeech(base, CosyTts.body(text, emotion, model))

/** Sends a text to a voice server and gets the sound file back. An empty server or an error returns empty sound, so we can switch elsewhere. */
internal fun postSpeech(base: String, body: String): ByteArray {
    if (base.isBlank()) return ByteArray(0)
    var conn: HttpURLConnection? = null
    return try {
        conn = URL(base.trimEnd('/') + "/v1/audio/speech").openConnection() as HttpURLConnection
        conn.connectTimeout = 2_000
        conn.readTimeout = 60_000
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        if (code !in 200..299) {
            try {
                conn.errorStream?.use { it.readBytes() }
            } catch (_: Exception) {
            }
            ByteArray(0)
        } else {
            conn.inputStream.use { it.readBytes() }
        }
    } catch (_: Exception) {
        ByteArray(0)
    } finally {
        conn?.disconnect()
    }
}

/** Measures the volume of a microphone chunk, for the display. */
private fun levelOf(frame: ShortArray): Float {
    var acc = 0.0
    for (s in frame) acc += s * s.toDouble()
    val rms = kotlin.math.sqrt(acc / frame.size)
    return (rms / 4000.0).toFloat().coerceIn(0f, 1f)
}

private data class Wav(val rate: Int, val channels: Int, val pcm: ByteArray, val raw: ByteArray)

/** Really plays the voice on the robot: gets the sound, plays it, and in RuxFace mode sends the volume to the mouth as it plays. */
class PlayingTts(
    private val remote: com.geeui.voice.engine.ClipTts,
    private val cacheDir: File,
    private val audio: Context,
    private val prosody: () -> com.geeui.voiceemo.Prosody = { com.geeui.voiceemo.Prosody.NEUTRAL },
    /** Voix Lemonade capable d'ouvrir un flux PCM ; null = flux désactivé. */
    private val streamSource: com.geeui.voice.engine.LemonadeTts? = null,
    /** Faux quand la phrase est prévue pour un autre moteur (CosyVoice). */
    private val streamWanted: () -> Boolean = { true },
) : TextToSpeech {
    private var player: MediaPlayer? = null
    private var track: AudioTrack? = null
    private val cancelled = AtomicBoolean(false)
    private val gate = Any()
    private var started = false
    private var audible: (() -> Unit)? = null
    @Volatile private var envelope: com.geeui.voice.bus.SpeechEnvelope? = null
    @Volatile private var activeStream: com.geeui.voice.engine.SpeechStream? = null

    override fun whenAudible(action: (() -> Unit)?) {
        audible = action
    }

    override fun speak(text: String, language: String) {
        cancelled.set(false)
        VoiceHud.mode = "talk"
        ensureVolume()
        val source = streamSource
        if (source != null && streamWanted() && !cancelled.get()) {
            if (speakStreamed(source, text, language)) return
            if (cancelled.get()) {
                if (VoiceHud.mode == "talk") VoiceHud.mode = "idle"
                return
            }
            // Le flux a échoué avant le premier son : on reprend le chemin actuel (MP3, fichier, MediaPlayer).
        }
        try {
            remote.speak(text, language)
        } catch (e: Exception) {
            VoiceHud.line = e.message?.take(80) ?: "tts erreur"
            VoiceHud.mode = "idle"
            return
        }
        val bytes = remote.lastAudio
        if (bytes.isEmpty() || bytes[0] == '{'.code.toByte()) {
            VoiceHud.diag = if (bytes.isEmpty()) "serveur vide" else "serveur: ${String(bytes).take(90)}"
            VoiceHud.line = VoiceHud.diag
            if (VoiceHud.mode == "talk") VoiceHud.mode = "idle"
            return
        }
        VoiceHud.diag = "serveur ${bytes.size} o ${kindOf(bytes)}"
        VoiceHud.line = VoiceHud.diag
        val file = clipFile(bytes)
        // RuxFace: the mouth follows the loudness of the clip (PCM WAV only; else RuxFace simulates it)
        envelope = if (file.name.endsWith(".wav") && RuxFaceLink.active(audio)) {
            try { com.geeui.voice.bus.SpeechEnvelope.fromWav(file.readBytes()) } catch (_: Exception) { null }
        } else null
        playWithPlayer(file)
    }

    /** Stops everything cleanly: microphone, recognizer, antenna light, and detaches from the robot service. */
    override fun stop() {
        cancelled.set(true)
        remote.stop()
        try {
            activeStream?.close()
        } catch (_: Exception) {
        }
        synchronized(gate) {
            releasePlayer()
            releaseTrack()
        }
    }

    /** Stops and releases the usual player. */
    private fun releasePlayer() {
        val mp = player
        player = null
        if (mp == null) return
        if (started) {
            try {
                mp.stop()
            } catch (_: IllegalStateException) {
            }
        }
        started = false
        try {
            mp.release()
        } catch (_: Exception) {
        }
    }

    /** Audio settings so the sound comes out well on the robot speaker. */
    @Suppress("DEPRECATION")
    private fun speechAttrs(): AudioAttributes =
        AudioAttributes.Builder()
            .setLegacyStreamType(AudioManager.STREAM_MUSIC)
            .build()

    /** Makes sure the volume is not at zero before speaking. */
    private fun ensureVolume() {
        val am = audio.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        if (am.getStreamVolume(AudioManager.STREAM_MUSIC) == 0) {
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            am.setStreamVolume(AudioManager.STREAM_MUSIC, (max / 2).coerceAtLeast(1), 0)
        }
    }

    /** Stops and releases the raw-sound player. */
    private fun releaseTrack() {
        val t = track
        track = null
        if (t == null) return
        try {
            t.pause()
            t.flush()
        } catch (_: IllegalStateException) {
        }
        try {
            t.release()
        } catch (_: Exception) {
        }
    }

    /** Writes the received sound into a temporary file, for the player. */
    private fun clipFile(bytes: ByteArray): File {
        if (encoded(bytes)) {
            val ext = if (bytes[0] == 'O'.code.toByte()) "ogg" else "mp3"
            return File(cacheDir, "tts.$ext").also { it.writeBytes(bytes) }
        }
        val wav = parseWav(bytes)
        val file = File(cacheDir, "tts.wav")
        val body = when {
            wav != null -> pcmToWav(wav.pcm, wav.rate, wav.channels)
            bytes.size > 12 && bytes[0] == 'R'.code.toByte() -> bytes
            else -> pcmToWav(bytes, 24_000, 1)
        }
        file.writeBytes(body)
        return file
    }

    /** Turns raw sound into a playable WAV file. */
    private fun pcmToWav(pcm: ByteArray, rate: Int, channels: Int): ByteArray {
        val header = ByteArray(44)
        val dataSize = pcm.size
        val block = channels * 2
        fun put(at: Int, s: String) = s.toByteArray().copyInto(header, at)
        fun le32(at: Int, v: Int) {
            header[at] = (v and 0xff).toByte()
            header[at + 1] = ((v shr 8) and 0xff).toByte()
            header[at + 2] = ((v shr 16) and 0xff).toByte()
            header[at + 3] = ((v shr 24) and 0xff).toByte()
        }
        fun le16(at: Int, v: Int) {
            header[at] = (v and 0xff).toByte()
            header[at + 1] = ((v shr 8) and 0xff).toByte()
        }
        put(0, "RIFF")
        le32(4, 36 + dataSize)
        put(8, "WAVE")
        put(12, "fmt ")
        le32(16, 16)
        le16(20, 1)
        le16(22, channels)
        le32(24, rate)
        le32(28, rate * block)
        le16(32, block)
        le16(34, 16)
        put(36, "data")
        le32(40, dataSize)
        return header + pcm
    }

    /**
     * Lecture en flux PCM. Rend vrai si la phrase a été traitée (jouée, ou coupée après le début du son).
     * Rend faux si le flux a échoué avant le premier son : l'appelant reprend alors le chemin MP3.
     * Une réponse qui n'est pas du PCM (MP3, WAV) est jouée telle quelle par le chemin fichier, sans nouvelle requête.
     */
    private fun speakStreamed(source: com.geeui.voice.engine.LemonadeTts, text: String, language: String): Boolean {
        val stream = try {
            source.openStream(text, language)
        } catch (_: Exception) {
            null
        } ?: return false
        activeStream = stream
        var startedSound = false
        var t: AudioTrack? = null
        val aligner = com.geeui.voice.engine.PcmAligner()
        val pending = java.io.ByteArrayOutputStream()
        val collected = java.io.ByteArrayOutputStream()
        var writtenBytes = 0L
        val followMouth = RuxFaceLink.active(audio)
        try {
            if (!stream.ok) return false
            val buf = ByteArray(8192)
            // Premiers octets, pour reconnaître une réponse qui n'est pas du PCM.
            val head = java.io.ByteArrayOutputStream()
            while (head.size() < 12) {
                val n = stream.read(buf)
                if (n < 0) break
                if (n > 0) head.write(buf, 0, n)
            }
            val first = head.toByteArray()
            if (!com.geeui.voice.engine.PcmStream.acceptAsPcm(stream.contentType, first)) {
                val rest = java.io.ByteArrayOutputStream()
                rest.write(first)
                while (true) {
                    val n = stream.read(buf)
                    if (n < 0) break
                    if (n > 0) rest.write(buf, 0, n)
                }
                val bytes = rest.toByteArray()
                if (cancelled.get()) return true
                val lead = String(bytes, 0, minOf(bytes.size, 16), Charsets.US_ASCII).trimStart()
                if (bytes.isEmpty() || lead.startsWith("{") || lead.startsWith("<") || lead.startsWith("[")) return false
                // Fichier complet reçu (par exemple MP3 de Kokoro) : chemin fichier actuel.
                playReceivedFile(bytes)
                return true
            }

            fun feed(chunk: ByteArray, len: Int) {
                val even = aligner.push(chunk, len)
                if (even.isEmpty()) return
                collected.write(even)
                if (followMouth) {
                    envelope = try {
                        com.geeui.voice.bus.SpeechEnvelope.fromPcm16(collected.toByteArray(), com.geeui.voice.engine.PcmStream.RATE, 1)
                    } catch (_: Exception) {
                        envelope
                    }
                }
                if (!startedSound) {
                    pending.write(even)
                    if (pending.size() >= com.geeui.voice.engine.PcmStream.PREROLL_BYTES) {
                        t = startPcmTrack()
                        startedSound = t != null
                        if (startedSound) writtenBytes += writeAll(t!!, pending.toByteArray())
                        pending.reset()
                    }
                } else {
                    writtenBytes += writeAll(t!!, even)
                    sendMouthLevel(t!!)
                }
            }

            feed(first, first.size)
            var cut = false
            try {
                while (!cancelled.get()) {
                    val n = stream.read(buf)
                    if (n < 0) break
                    if (n > 0) feed(buf, n)
                }
            } catch (_: Exception) {
                cut = true
            }
            if (cancelled.get()) return true
            if (!startedSound) {
                val left = pending.toByteArray()
                if (left.isEmpty()) return false // flux vide, ou coupé avant le son
                t = startPcmTrack()
                if (t == null) return false
                startedSound = true
                writtenBytes += writeAll(t!!, left)
                pending.reset()
            }
            if (cut) VoiceHud.diag = "flux coupé après le début"
            drainPcmTrack(t!!, writtenBytes, followMouth)
            if (collected.size() > 0) {
                try {
                    File(cacheDir, "tts.wav").writeBytes(pcmToWav(collected.toByteArray(), com.geeui.voice.engine.PcmStream.RATE, 1))
                } catch (_: Exception) {
                }
            }
            return true
        } catch (_: Exception) {
            // Après le début du son, on ne rejoue pas la phrase.
            return startedSound
        } finally {
            activeStream = null
            stream.close()
            if (startedSound || t != null) {
                VoiceHud.hearAfter = System.currentTimeMillis() + 800
                VoiceHud.playing = false
                if (envelope != null && followMouth) RuxFaceLink.level(audio, 0f, 0)
                envelope = null
                if (cancelled.get()) VoiceHud.diag = "coupé (micro)"
                if (VoiceHud.mode == "talk") VoiceHud.mode = "idle"
                synchronized(gate) {
                    if (track === t) releaseTrack()
                    releaseBoost()
                }
            }
        }
    }

    /** Joue un fichier complet déjà reçu, comme le chemin actuel. */
    private fun playReceivedFile(bytes: ByteArray) {
        VoiceHud.diag = "serveur ${bytes.size} o ${kindOf(bytes)}"
        VoiceHud.line = VoiceHud.diag
        val file = clipFile(bytes)
        envelope = if (file.name.endsWith(".wav") && RuxFaceLink.active(audio)) {
            try { com.geeui.voice.bus.SpeechEnvelope.fromWav(file.readBytes()) } catch (_: Exception) { null }
        } else null
        playWithPlayer(file)
    }

    /** Ouvre une piste PCM 16 bits mono 24 000 Hz en mode flux, et la démarre. */
    private fun startPcmTrack(): AudioTrack? {
        val rate = com.geeui.voice.engine.PcmStream.RATE
        val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return null
        val size = maxOf(min, com.geeui.voice.engine.PcmStream.PREROLL_BYTES * 2)
        val t = try {
            AudioTrack(
                speechAttrs(),
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
                size,
                AudioTrack.MODE_STREAM,
                AudioManager.AUDIO_SESSION_ID_GENERATE,
            )
        } catch (_: Exception) {
            return null
        }
        if (t.state != AudioTrack.STATE_INITIALIZED) {
            try { t.release() } catch (_: Exception) {}
            return null
        }
        synchronized(gate) {
            if (cancelled.get()) {
                t.release()
                return null
            }
            track = t
        }
        shapeTrack(t)
        VoiceHud.playing = true
        t.play()
        val action = audible
        audible = null
        action?.invoke()
        return t
    }

    /** Écrit tout le bloc dans la piste. Rend le nombre d'octets écrits. */
    private fun writeAll(t: AudioTrack, data: ByteArray): Long {
        var off = 0
        while (off < data.size && !cancelled.get()) {
            val n = t.write(data, off, data.size - off)
            if (n <= 0) break
            off += n
        }
        return off.toLong()
    }

    /** Attend que les échantillons écrits soient joués, en suivant la position réelle de la piste. */
    private fun drainPcmTrack(t: AudioTrack, writtenBytes: Long, followMouth: Boolean) {
        val frames = writtenBytes / 2
        val began = System.currentTimeMillis()
        val limit = frames * 1000L / com.geeui.voice.engine.PcmStream.RATE + 3_000L
        while (!cancelled.get()) {
            val head = try { t.playbackHeadPosition.toLong() and 0xffffffffL } catch (_: Exception) { frames }
            if (followMouth) sendMouthLevel(t)
            if (head >= frames) break
            if (System.currentTimeMillis() - began > limit) break
            try {
                Thread.sleep(com.geeui.voice.bus.RuxFaceProtocol.LEVEL_PERIOD_MS)
            } catch (_: InterruptedException) {
                break
            }
        }
    }

    /** Envoie à la bouche le volume du PCM à la position réellement jouée, avec l'avance habituelle de 50 ms. */
    private fun sendMouthLevel(t: AudioTrack) {
        val env = envelope ?: return
        val head = try { t.playbackHeadPosition } catch (_: Exception) { return }
        val ms = (head.toLong() * 1000L / com.geeui.voice.engine.PcmStream.RATE).toInt()
        RuxFaceLink.level(audio, env.at(ms + LEVEL_LEAD_MS))
    }

    /**
     * Prosodie sur AudioTrack : la vitesse seulement si le serveur ne l'a pas déjà appliquée, et le gain.
     * AudioTrack n'a pas de réglage de hauteur séparé : la hauteur de MediaPlayer n'est pas reproduite.
     */
    private fun shapeTrack(t: AudioTrack) {
        val p = prosody()
        if (p.isNeutral) return
        val speed = if (remote.speedApplied) 1f else p.speed
        if (speed != 1f) {
            try {
                t.playbackRate = (com.geeui.voice.engine.PcmStream.RATE * speed).toInt().coerceAtLeast(1)
            } catch (e: Exception) {
                VoiceHud.diag = "prosodie: ${e.javaClass.simpleName}"
            }
        }
        try {
            if (p.gain < 1f) {
                t.setVolume(p.gain)
            } else if (p.gain > 1f) {
                val mB = (2000.0 * kotlin.math.log10(p.gain.toDouble())).toInt()
                boost = android.media.audiofx.LoudnessEnhancer(t.audioSessionId).apply {
                    setTargetGain(mB)
                    enabled = true
                }
            }
        } catch (e: Exception) {
            VoiceHud.diag = "gain: ${e.javaClass.simpleName}"
        }
    }

    /** Plays a file with the usual player, and sends the volume to RuxFace if an envelope is available. */
    private fun playWithPlayer(file: File) {
        val done = java.util.concurrent.CountDownLatch(1)
        val mp = MediaPlayer()
        val input = java.io.FileInputStream(file)
        try {
            synchronized(gate) {
                if (cancelled.get()) {
                    mp.release()
                    return
                }
                player = mp
                started = false
                mp.setOnCompletionListener { done.countDown() }
                mp.setOnErrorListener { _, what, extra ->
                    VoiceHud.diag = "audio $what/$extra"
                    VoiceHud.line = VoiceHud.diag
                    done.countDown()
                    true
                }
                mp.setDataSource(input.fd)
                mp.prepare()
                shape(mp)
                VoiceHud.playing = true
                mp.start()
                started = true
                val action = audible
                audible = null
                action?.invoke()
            }
            while (!cancelled.get() && !done.await(com.geeui.voice.bus.RuxFaceProtocol.LEVEL_PERIOD_MS, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                envelope?.let { env ->
                    val pos = try { mp.currentPosition } catch (_: IllegalStateException) { -1 }
                    if (pos >= 0) RuxFaceLink.level(audio, env.at(pos + LEVEL_LEAD_MS))
                }
            }
            if (envelope != null) RuxFaceLink.level(audio, 0f, 0)
            envelope = null
            if (cancelled.get()) VoiceHud.diag = "coupé (micro)"
        } catch (e: Exception) {
            VoiceHud.diag = "audio: ${e.javaClass.simpleName}"
            VoiceHud.line = VoiceHud.diag
            done.countDown()
        } finally {
            VoiceHud.hearAfter = System.currentTimeMillis() + 800
            VoiceHud.playing = false
            try {
                input.close()
            } catch (_: Exception) {
            }
            if (VoiceHud.mode == "talk") VoiceHud.mode = "idle"
            synchronized(gate) {
                if (player === mp) releasePlayer()
                releaseBoost()
            }
        }
    }

    private var boost: android.media.audiofx.LoudnessEnhancer? = null

    /** Applies the voice colouring (speed, pitch, volume) on the robot player, if the server has not already done it. */
    private fun shape(mp: MediaPlayer) {
        val p = prosody()
        if (p.isNeutral) return
        val speed = if (remote.speedApplied) 1f else p.speed
        if (speed != 1f || p.pitch != 1f) {
            try {
                // May start the prepared player right away; the start() that follows is then a no-op.
                mp.playbackParams = mp.playbackParams.setSpeed(speed).setPitch(p.pitch)
            } catch (e: Exception) {
                VoiceHud.diag = "prosodie: ${e.javaClass.simpleName}"
            }
        }
        try {
            if (p.gain < 1f) {
                mp.setVolume(p.gain, p.gain)
            } else if (p.gain > 1f) {
                val mB = (2000.0 * kotlin.math.log10(p.gain.toDouble())).toInt()
                boost = android.media.audiofx.LoudnessEnhancer(mp.audioSessionId).apply {
                    setTargetGain(mB)
                    enabled = true
                }
            }
        } catch (e: Exception) {
            VoiceHud.diag = "gain: ${e.javaClass.simpleName}"
        }
    }

    /** Cancels a temporary volume adjustment. */
    private fun releaseBoost() {
        val b = boost
        boost = null
        try {
            b?.release()
        } catch (_: Exception) {
        }
    }

    /** Says whether the received file looks like a wav, an mp3, or something else (useful in diagnosis). */
    private fun kindOf(bytes: ByteArray): String {
        if (bytes.size >= 4 && bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte()) return "wav"
        if (bytes.size >= 4 && bytes[0] == 'O'.code.toByte() && bytes[1] == 'g'.code.toByte()) return "ogg"
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && (bytes[1].toInt() and 0xE0) == 0xE0) return "mp3"
        if (bytes.size >= 3 && bytes[0] == 'I'.code.toByte() && bytes[1] == 'D'.code.toByte()) return "mp3"
        return "inconnu"
    }

    /** Plays raw sound, sample by sample. */
    private fun playPcm(wav: Wav) {
        playWithPlayer(clipFile(wav.raw))
    }

    /** Plays a sound file (wav or other). */
    private fun playFile(bytes: ByteArray) {
        playWithPlayer(clipFile(bytes))
    }

    /** Reads a WAV file header, or nothing if it is not in a format that can be played as is. */
    private fun parseWav(wav: ByteArray): Wav? {
        if (wav.size < 44 || wav[0] != 'R'.code.toByte()) return null
        var rate = 0
        var channels = 1
        var bits = 0
        var format = 0
        var pcm: ByteArray? = null
        var i = 12
        while (i + 8 <= wav.size) {
            val id = String(wav, i, 4, Charsets.US_ASCII)
            val size = leInt(wav, i + 4)
            val start = i + 8
            if (size < 0 || start > wav.size) break
            if (id == "fmt " && start + 16 <= wav.size) {
                format = leShort(wav, start)
                channels = leShort(wav, start + 2)
                rate = leInt(wav, start + 4)
                bits = leShort(wav, start + 14)
                if (format == 0xFFFE && start + 26 <= wav.size) format = leShort(wav, start + 24)
            } else if (id == "data" && size > 0) {
                pcm = wav.copyOfRange(start, (start + size).coerceAtMost(wav.size))
                break
            }
            i = start + size + (size and 1)
        }
        val data = pcm ?: return null
        if (channels !in 1..2 || rate !in 8_000..48_000) return null
        val samples = when {
            format == 1 && bits == 16 -> data
            format == 3 && bits == 32 -> floatToS16(data)
            format == 1 && bits == 32 -> int32ToS16(data)
            else -> return null
        }
        if (samples.isEmpty() || samples.size > 2_000_000) return null
        return Wav(rate, channels, samples, wav)
    }

    /** True if the file is not raw sound (mp3, and so on). */
    private fun encoded(bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
        val b0 = bytes[0].toInt() and 0xff
        val b1 = bytes[1].toInt() and 0xff
        if (b0 == 0xff && (b1 and 0xe0) == 0xe0) return true
        val head = String(bytes, 0, 4.coerceAtMost(bytes.size), Charsets.US_ASCII)
        return head.startsWith("ID3") || head.startsWith("OggS") || head.startsWith("fLaC")
    }

    /** Converts a sound in decimal numbers to the usual 16-bit format. */
    private fun floatToS16(src: ByteArray): ByteArray {
        val n = src.size / 4
        val out = ByteArray(n * 2)
        val buf = java.nio.ByteBuffer.wrap(src).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until n) {
            val sample = (buf.getFloat(i * 4).coerceIn(-1f, 1f) * 32767f).toInt()
            out[i * 2] = (sample and 0xff).toByte()
            out[i * 2 + 1] = ((sample shr 8) and 0xff).toByte()
        }
        return out
    }

    /** Converts 32-bit sound to 16-bit. */
    private fun int32ToS16(src: ByteArray): ByteArray {
        val n = src.size / 4
        val out = ByteArray(n * 2)
        for (i in 0 until n) {
            out[i * 2] = src[i * 4 + 2]
            out[i * 2 + 1] = src[i * 4 + 3]
        }
        return out
    }

    /** Reads a small number from a file, in WAV byte order. */
    private fun leShort(b: ByteArray, at: Int): Int {
        if (at + 1 >= b.size) return 0
        return (b[at].toInt() and 0xff) or ((b[at + 1].toInt() and 0xff) shl 8)
    }

    /** Reads a larger number from a file, in WAV byte order. */
    private fun leInt(b: ByteArray, at: Int): Int {
        if (at + 3 >= b.size) return 0
        return (b[at].toInt() and 0xff) or
            ((b[at + 1].toInt() and 0xff) shl 8) or
            ((b[at + 2].toInt() and 0xff) shl 16) or
            ((b[at + 3].toInt() and 0xff) shl 24)
    }
}

/** A small lead (50 ms) when sending the volume to the mouth, so it opens a little before the sound. */
private const val LEVEL_LEAD_MS = 50
