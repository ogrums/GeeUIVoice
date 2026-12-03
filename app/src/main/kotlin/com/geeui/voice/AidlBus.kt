/** Envoie les ordres (visage, mouvement, lumière, parole) au service interne du robot. */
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

/** Relais vers le service du robot. Un mouvement allume d'abord l'alimentation des moteurs. À la connexion, la lumière de l'antenne est éteinte si une session précédente l'avait laissée allumée. */
class AidlBus(context: Context) : RobotBus, ServiceConnection {
    private val appContext: Context = context.applicationContext
    private var remote: IBinder? = null
    private var motorOn = false
    /** Vrai une fois que l'on a éteint l'antenne au premier branchement, pour ne pas le refaire à chaque reconnexion. */
    private var startedDark = false
    /** Action appelée dès que le service du robot est joignable (et à chaque reconnexion). */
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

    /** Le service du robot vient d'être trouvé : on s'y accroche, on réenregistre l'écoute de parole, et on éteint l'antenne au premier branchement. */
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

    /** Le service du robot n'est plus joignable : on oublie la connexion. */
    override fun onServiceDisconnected(name: ComponentName?) {
        remote = null
        motorOn = false
        Log.i(TAG, "letianpai unbound")
    }

    /** Vrai si le service du robot est actuellement joignable. */
    fun connected(): Boolean = remote != null

    /** Se détache du service et arrête le fil des visages. On peut l'appeler plusieurs fois sans risque. */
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

    /** Allume l'alimentation des moteurs (jambes et anti-chute), une seule fois. */
    private fun openMotor() {
        if (motorOn) return
        call("setMcuCommand", "powerControl", """{"function":3,"status":1}""")
        call("setMcuCommand", "powerControl", """{"function":5,"status":1}""")
        motorOn = true
    }

    /** Enregistre le visage demandé. En mode RuxFace, on n'envoie pas de vidéo à GeeUIFace (RuxFace le dessine déjà). Sinon, la demande est mise en file pour le service du robot. */
    override fun showFace(faceId: String) {
        VoiceHud.recordFace(faceId)
        // RuxFace backend: the face on screen is computed from VoiceHud and sent to RuxFace by VoiceLoop;
        // GeeUIFace is left alone (no clip decoded behind RuxFace).
        if (RuxFaceLink.active(appContext)) return
        faceGate.execute { sendFace(faceId) }
    }

    /** Envoie vraiment le changement de visage, en évitant de répéter le même trop tôt et en laissant un court délai au décodeur vidéo du robot. */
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

    /** Envoie une commande d'application au service du robot. */
    fun appCmd(command: String, data: String) {
        call("setAppCmd", command, data)
    }

    /** Demande ou signale un état du robot. */
    fun robotStatusCmd(command: String, data: String) {
        call("setRobotStatusCmd", command, data)
    }

    /** Demande au robot de sortir de l'écran éteint ou très sombre. */
    fun exitDarkScreen() {
        robotStatusCmd("controlDisplayMode", "exitDarkScreen")
    }

    /** Demande au service d'origine de lâcher le micro, pour que nous puissions écouter. */
    fun pauseLexAudio() {
        robotStatusCmd("stop_audio_service", "stop_audio_service")
    }

    /** Rend le micro au service d'origine, pour qu'il puisse à nouveau entendre « Hi RUX ». */
    fun resumeLexAudio() {
        robotStatusCmd("start_audio_service", "start_audio_service")
    }

    /** S'abonne aux événements de parole du service d'origine (réveil, etc.). */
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

    /** Se désabonne de ces événements. */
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

    /** Envoie une commande nommée au service du robot. Une commande inconnue ou un service coupé est noté, sans faire planter l'application. */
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
