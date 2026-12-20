/** Concrete link to the RuxFace app: know if it is there, change the face, open the mouth, bring it to the front. */
package com.geeui.voice

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import com.geeui.voice.bus.FaceBackend
import com.geeui.voice.bus.RuxFaceProtocol
import com.geeui.voice.bus.SfxMute
import com.geeui.voice.bus.ShutterFx

/** Drives RuxFace from GeeUIVoice. If RuxFace is not installed, everything stays as before (GeeUIFace videos). Its presence is checked at most every 10 seconds. */
object RuxFaceLink {
    private const val TAG = "GeeUIVoiceRux"

    @Volatile var backend: FaceBackend = FaceBackend.GEEUIFACE

    /** Setting shutter_fx: OFF (default) = no "photo taken" animation; VIDEO / IA = the animation and its sound, played by RuxFace. */
    @Volatile var shutterFx: ShutterFx = ShutterFx.OFF

    /** Until when the microphone must ignore the shutter sound (sfxUntil); read by the listening loop. */
    val sfx = SfxMute()

    @Volatile private var installed = false
    @Volatile private var checkedAt = -1L
    @Volatile private var lastFace = ""
    @Volatile private var lastFaceAt = 0L
    @Volatile private var lastFrontAt = 0L
    @Volatile private var lastMoodE = -1f
    @Volatile private var lastMoodV = -1f
    @Volatile private var lastMoodC = -1f

    /** True if the setting chooses RuxFace and the app is actually installed. */
    fun active(context: Context): Boolean {
        if (backend != FaceBackend.RUXFACE) return false
        val now = SystemClock.elapsedRealtime()
        if (checkedAt < 0 || now - checkedAt > 10_000L) {
            val first = checkedAt < 0
            val was = installed
            installed = try {
                context.packageManager.getPackageInfo(RuxFaceProtocol.PACKAGE, 0); true
            } catch (_: Exception) { false }
            checkedAt = now
            if (first || was != installed) {
                Log.i(TAG, if (installed) "RuxFace présent : visage vectoriel" else "RuxFace absent : repli GeeUIFace")
            }
        }
        return installed
    }

    /** Asks RuxFace to show this face (and sends it again from time to time, in case the app was restarted). */
    fun face(context: Context, id: String) {
        if (id.isBlank()) return
        val now = SystemClock.elapsedRealtime()
        if (id == lastFace && now - lastFaceAt < RuxFaceProtocol.RESEND_MS) return
        val changed = id != lastFace
        lastFace = id; lastFaceAt = now
        send(context, Intent(RuxFaceProtocol.ACTION_STATE).putExtra("face", id))
        if (changed) EventLog.add("ruxface face $id")
    }

    /** Sends the voice volume, to open the mouth more or less. */
    fun level(context: Context, level: Float, holdMs: Int = RuxFaceProtocol.LEVEL_HOLD_MS) {
        send(context, Intent(RuxFaceProtocol.ACTION_LEVEL).putExtra("level", level.coerceIn(0f, 1f)).putExtra("hold", holdMs))
    }

    /** Sends a detailed setting (eyes, mouth, a small action). */
    fun params(context: Context, json: String) {
        send(context, Intent(RuxFaceProtocol.ACTION_PARAMS).putExtra("json", json))
        EventLog.add("ruxface params $json")
    }

    /** Sends an orthogonal eye-contact target (gx, gy in -1..1) without touching the current preset. */
    fun gaze(
        context: Context,
        gx: Float,
        gy: Float,
        ttlMs: Int = RuxFaceProtocol.GAZE_TTL_MS,
        micro: String? = null,
    ) {
        val intent = Intent(RuxFaceProtocol.ACTION_GAZE)
            .putExtra("gx", gx.coerceIn(-1f, 1f))
            .putExtra("gy", gy.coerceIn(-1f, 1f))
            .putExtra("ttl", ttlMs)
        if (!micro.isNullOrBlank()) intent.putExtra("micro", micro)
        send(context, intent)
    }

    /** Sends the slow mood vector (0..1) to RuxFace, deduplicated when unchanged. */
    fun mood(context: Context, energy: Float, valence: Float, curiosity: Float) {
        val e = energy.coerceIn(0f, 1f)
        val v = valence.coerceIn(0f, 1f)
        val c = curiosity.coerceIn(0f, 1f)
        if (kotlin.math.abs(e - lastMoodE) < 0.02f &&
            kotlin.math.abs(v - lastMoodV) < 0.02f &&
            kotlin.math.abs(c - lastMoodC) < 0.02f
        ) return
        lastMoodE = e; lastMoodV = v; lastMoodC = c
        send(
            context,
            Intent(RuxFaceProtocol.ACTION_MOOD)
                .putExtra("energy", e)
                .putExtra("valence", v)
                .putExtra("curiosity", c),
        )
    }

    /** Brings RuxFace to the front. At most every 4 seconds, except a forced request (at startup). */
    fun front(context: Context, force: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastFrontAt < 4_000L) return
        lastFrontAt = now
        try {
            val launch = Intent().setClassName(RuxFaceProtocol.PACKAGE, RuxFaceProtocol.ACTIVITY)
                .putExtra("renderer", "gl")
                .putExtra("auto", false)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (lastFace.isNotBlank()) launch.putExtra("face", lastFace)
            context.startActivity(launch)
            EventLog.add("ruxface front")
        } catch (e: Exception) {
            Log.e(TAG, "start RuxFace failed", e)
            checkedAt = -1L   // re-check installation next time
        }
    }

    /** True if the animation can run: RuxFace is the face, installed, and the setting is not off. */
    fun shutterOn(context: Context): Boolean = shutterFx != ShutterFx.OFF && active(context)

    /** The animation starts (eyes become the shutter icon, then [countdown] seconds are counted, 0 = none). RuxFace plays the closing sound. */
    fun shutterBegin(context: Context, countdown: Int, shots: Int) {
        val fx = shutterFx
        if (fx == ShutterFx.OFF) return
        sfx.arm(System.currentTimeMillis(), fx)
        send(context, shutterIntent("begin", fx).putExtra("countdown", countdown).putExtra("shots", shots))
        EventLog.add("ruxface obturateur begin countdown=$countdown shots=$shots son=${fx.sound}")
    }

    /** A photo was really taken just now (number [n] out of [of]): flash and click. The last one starts the return of the face. */
    fun shutterShot(context: Context, n: Int, of: Int) {
        val fx = shutterFx
        if (fx == ShutterFx.OFF) return
        sfx.shot(System.currentTimeMillis(), fx)
        send(context, shutterIntent("shot", fx).putExtra("n", n).putExtra("of", of))
        EventLog.add("ruxface obturateur shot $n/$of sfxUntil=${sfx.sfxUntil}")
    }

    /** The sequence stops before its last photo (camera failure, cancel): the face comes back. Not needed after the last photo. */
    fun shutterEnd(context: Context) {
        val fx = shutterFx
        if (fx == ShutterFx.OFF) return
        send(context, shutterIntent("end", fx))
        EventLog.add("ruxface obturateur end")
    }

    /** Builds a shutter message; the sound is chosen by the setting and played by RuxFace. */
    private fun shutterIntent(mode: String, fx: ShutterFx): Intent =
        Intent(RuxFaceProtocol.ACTION_SHUTTER).putExtra("mode", mode).putExtra("sound", fx.sound)

    /** Sends a message to RuxFace. A failure is logged, without crashing the app. */
    private fun send(context: Context, intent: Intent) {
        try {
            context.sendBroadcast(intent.setPackage(RuxFaceProtocol.PACKAGE))
        } catch (e: Exception) {
            Log.e(TAG, "broadcast ${intent.action} failed", e)
        }
    }
}
