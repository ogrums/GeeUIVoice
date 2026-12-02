package com.geeui.voice

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Parcel
import android.os.SystemClock
import android.util.Log
import com.geeui.voice.bus.LtpApi
import com.geeui.voice.bus.RobotBus
import com.geeui.voice.bus.faceCommand
import java.util.concurrent.Executors

/** Forwards skills to the robot process. Motion opens the servo rail first. */
class AidlBus(context: Context) : RobotBus, ServiceConnection {
    private val appContext: Context = context.applicationContext
    private var remote: IBinder? = null
    private var motorOn = false
    private var startedDark = false
    /** Invoked on the binder thread when Letianpai is bound (and again if rebound). */
    var onConnected: (() -> Unit)? = null
    private var speechCallback: IBinder? = null
    private val faceGate = Executors.newSingleThreadExecutor { r ->
        Thread(r, "geeui-face").apply { isDaemon = true }
    }
    private var lastFaceSent = ""
    private var lastFaceAt = 0L

    init {
        val intent = Intent("android.intent.action.LETIANPAI")
            .setPackage("com.renhejia.robot.letianpaiservice")
        appContext.bindService(intent, this, Context.BIND_AUTO_CREATE)
    }

    override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
        remote = service
        Log.i(TAG, "letianpai bound")
        speechCallback?.let { registerSpeechCallback(it) }
        // A light left on by a previous run (killed app, update) would otherwise stay on: start dark.
        if (!startedDark) {
            startedDark = true
            antennaLight(false, 0)
        }
        onConnected?.invoke()
    }

    override fun onServiceDisconnected(name: ComponentName?) {
        remote = null
        motorOn = false
        Log.i(TAG, "letianpai unbound")
    }

    fun connected(): Boolean = remote != null

    /** Unbinds Letianpai and stops the face thread. Safe to call more than once. */
    fun close() {
        onConnected = null
        try {
            unregisterSpeechCallback()
        } catch (_: Exception) {
        }
        try {
            appContext.unbindService(this)
        } catch (_: Exception) {
        }
        remote = null
        motorOn = false
        faceGate.shutdownNow()
    }

    override fun speechCmd(command: String, data: String) {
        call("setSpeechCmd", command, data)
    }

    override fun speakText(text: String) {
        call("setTTS", "speakText", text)
    }

    override fun controlMotion(number: Int, step: Int, speed: Int) {
        if (remote == null) return
        openMotor()
        call(
            "setMcuCommand",
            "controlMotion",
            """{"motion":"null","number":$number,"speed":$speed,"desc":"null","id":0,"stepNum":$step}""",
        )
    }

    override fun ears(cmd: Int, step: Int, speedMs: Int, angle: Int) {
        if (remote == null) return
        openMotor()
        call(
            "setMcuCommand",
            "controlAntennaMotion",
            """{"cmd":$cmd,"step":$step,"speed":$speedMs,"angle":$angle}""",
        )
    }

    override fun antennaLight(on: Boolean, color: Int) {
        if (remote == null) return
        com.geeui.voice.bus.AntennaLight.guard.lit(on, System.currentTimeMillis())
        val state = if (on) "on" else "off"
        call(
            "setMcuCommand",
            "controlAntennaLight",
            """{"antenna_light":"$state","antenna_light_color":$color}""",
        )
    }

    /** Function 3 is the leg rail. Function 5 is the cliff rail. The face service turns both on. */
    private fun openMotor() {
        if (motorOn) return
        call("setMcuCommand", "powerControl", """{"function":3,"status":1}""")
        call("setMcuCommand", "powerControl", """{"function":5,"status":1}""")
        motorOn = true
    }

    override fun showFace(faceId: String) {
        VoiceHud.recordFace(faceId)
        // RuxFace backend: the face on screen is computed from VoiceHud and sent to RuxFace by VoiceLoop;
        // GeeUIFace is left alone (no clip decoded behind RuxFace).
        if (RuxFaceLink.active(appContext)) return
        faceGate.execute { sendFace(faceId) }
    }

    /**
     * Skip a repeated id (wake sends hear twice: accepted + onListen) and leave
     * a short gap so the RK3566 OMX decoder can switch clips without a SIGSEGV.
     */
    private fun sendFace(faceId: String) {
        val now = SystemClock.elapsedRealtime()
        if (faceId == lastFaceSent && now - lastFaceAt < FACE_SKIP_MS) {
            Log.i(TAG, "setExpression skip $faceId")
            return
        }
        val wait = FACE_GAP_MS - (now - lastFaceAt)
        if (lastFaceAt != 0L && wait > 0) {
            try {
                Thread.sleep(wait)
            } catch (_: InterruptedException) {
            }
        }
        call("setExpression", "controlFace", faceCommand(faceId))
        lastFaceSent = faceId
        lastFaceAt = SystemClock.elapsedRealtime()
    }

    fun appCmd(command: String, data: String) {
        call("setAppCmd", command, data)
    }

    fun robotStatusCmd(command: String, data: String) {
        call("setRobotStatusCmd", command, data)
    }

    /** Drop the Letianpai dark-sleep layer if the firmware accepts the command. */
    fun exitDarkScreen() {
        robotStatusCmd("controlDisplayMode", "exitDarkScreen")
    }

    /**
     * Best-effort pause of the stock wake-word path, then resume it at rest
     * so "Hi RUX" still works.
     *
     * The official firmware command (GeeUITaskService, open-source Lex
     * `LTPAudioService`) is [setRobotStatusCmd] with command and data both
     * `stop_audio_service` / `start_audio_service`. On DUI / 思必驰 builds
     * that reaches `RhjAudioManager.disableWakeup()`. On this robot the
     * "Hi RUX" engine is iFlytek VTN; `WakeManager.stopVtnWake()` is only
     * called from `BotService.onDestroy()`, so the 32 kHz uid-1000
     * `VOICE_RECOGNITION` session stays open. We still send the official
     * command (harmless, correct on DUI). Conversation capture uses
     * `VOICE_COMMUNICATION`, which Android 11 does not silence while that
     * session is up. Do not force-stop Lex.
     */
    fun pauseLexAudio() {
        robotStatusCmd("stop_audio_service", "stop_audio_service")
    }

    fun resumeLexAudio() {
        robotStatusCmd("start_audio_service", "start_audio_service")
    }

    /**
     * Register a manual [SpeechCallbackBinder] (transaction 28). Returns false
     * if Letianpai is not bound or the transact is rejected.
     */
    fun registerSpeechCallback(callback: IBinder): Boolean {
        speechCallback = callback
        val binder = remote ?: return false
        val out = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            out.writeInterfaceToken(LtpApi.TOKEN)
            out.writeStrongBinder(callback)
            val ok = binder.transact(LtpApi.code("registerSpeechCallback"), out, reply, 0)
            if (!ok) {
                Log.e(TAG, "registerSpeechCallback rejected")
                return false
            }
            reply.readException()
            Log.i(TAG, "registerSpeechCallback ok")
            true
        } catch (e: Exception) {
            Log.e(TAG, "registerSpeechCallback failed", e)
            false
        } finally {
            out.recycle()
            reply.recycle()
        }
    }

    fun unregisterSpeechCallback() {
        val callback = speechCallback ?: return
        speechCallback = null
        val binder = remote ?: return
        val out = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            out.writeInterfaceToken(LtpApi.TOKEN)
            out.writeStrongBinder(callback)
            val ok = binder.transact(LtpApi.code("unregisterSpeechCallback"), out, reply, 0)
            if (ok) reply.readException()
            Log.i(TAG, "unregisterSpeechCallback")
        } catch (e: Exception) {
            Log.e(TAG, "unregisterSpeechCallback failed", e)
        } finally {
            out.recycle()
            reply.recycle()
        }
    }

    private fun call(method: String, command: String, data: String) {
        val binder = remote ?: return
        val out = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            out.writeInterfaceToken(LtpApi.TOKEN)
            out.writeString(command)
            out.writeString(data)
            val ok = binder.transact(LtpApi.code(method), out, reply, 0)
            if (!ok) {
                Log.e(TAG, "$method rejected")
                VoiceHud.line = "mcu refusé"
                return
            }
            reply.readException()
            Log.i(TAG, "$method $command $data")
        } catch (e: Exception) {
            Log.e(TAG, "$method $command failed", e)
            VoiceHud.line = "mcu ${e.javaClass.simpleName}"
        } finally {
            out.recycle()
            reply.recycle()
        }
    }

    private companion object {
        const val TAG = "GeeUIVoice"
        const val FACE_SKIP_MS = 1500L
        const val FACE_GAP_MS = 300L
    }
}
