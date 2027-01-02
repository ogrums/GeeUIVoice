/** Sends orders (face, motion, light, speech) to the robot’s internal service. */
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

/** Relay to the robot service. A motion first turns on the motor power. On connection, the antenna light is turned off if a previous session had left it on. */
class AidlBus(context: Context) : RobotBus, ServiceConnection {
    private val appContext: Context = context.applicationContext
    private var remote: IBinder? = null
    private var motorOn = false
    /** True once the antenna has been turned off on the first connection, so it is not done again on every reconnection. */
    private var startedDark = false
    /** Action called as soon as the robot service is reachable (and on every reconnection). */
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

    /** The robot service has just been found: we attach to it, re-register speech listening, and turn the antenna off on the first connection. */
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

    /** The robot service is no longer reachable: the connection is forgotten. */
    override fun onServiceDisconnected(name: ComponentName?) {
        remote = null
        motorOn = false
        Log.i(TAG, "letianpai unbound")
    }

    /** True if the robot service is currently reachable. */
    fun connected(): Boolean = remote != null

    /** Detaches from the service and stops the face thread. It can be called several times safely. */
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

    /** Turns on motor power (legs and anti-fall), only once. */
    private fun openMotor() {
        if (motorOn) return
        call("setMcuCommand", "powerControl", """{"function":3,"status":1}""")
        call("setMcuCommand", "powerControl", """{"function":5,"status":1}""")
        motorOn = true
    }

    /** Records the requested face. In RuxFace mode, no video is sent to GeeUIFace (RuxFace already draws it). Otherwise the request is queued for the robot service. */
    /** Relays fine RuxFace parameters (eyes, blush, look, mouth, action) when RuxFace is active. */
    override fun showFaceParams(paramsJson: String) {
        if (RuxFaceLink.active(appContext)) {
            RuxFaceLink.params(appContext, paramsJson)
        }
    }

    override fun showFace(faceId: String) {
        VoiceHud.recordFace(faceId)
        // RuxFace backend: the face on screen is computed from VoiceHud and sent to RuxFace by VoiceLoop;
        // GeeUIFace is left alone (no clip decoded behind RuxFace).
        if (RuxFaceLink.active(appContext)) return
        faceGate.execute { sendFace(faceId) }
    }

    /** Really sends the face change, avoiding a repeat of the same one too soon and leaving a short delay for the robot’s video decoder. */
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

    /** Sends an application command to the robot service. */
    fun appCmd(command: String, data: String) {
        call("setAppCmd", command, data)
    }

    /** Asks for or reports a robot status. */
    fun robotStatusCmd(command: String, data: String) {
        call("setRobotStatusCmd", command, data)
    }

    /** Asks the robot to leave a dark or very dim screen. */
    fun exitDarkScreen() {
        robotStatusCmd("controlDisplayMode", "exitDarkScreen")
    }

    /** Asks the original service to release the microphone, so we can listen. */
    fun pauseLexAudio() {
        robotStatusCmd("stop_audio_service", "stop_audio_service")
    }

    /** Gives the microphone back to the original service, so it can hear “Hi RUX” again. */
    fun resumeLexAudio() {
        robotStatusCmd("start_audio_service", "start_audio_service")
    }

    /** Subscribes to speech events from the original service (wake, and so on). */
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

    /** Unsubscribes from those events. */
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

    /** Sends a named command to the robot service. An unknown command or a dropped service is logged, without crashing the app. */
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
