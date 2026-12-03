/** Concrete link to the RuxFace app: know if it is there, change the face, open the mouth, bring it to the front. */
package com.geeui.voice

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import com.geeui.voice.bus.FaceBackend
import com.geeui.voice.bus.RuxFaceProtocol

/** Drives RuxFace from GeeUIVoice. If RuxFace is not installed, everything stays as before (GeeUIFace videos). Its presence is checked at most every 10 seconds. */
object RuxFaceLink {
    private const val TAG = "GeeUIVoiceRux"

    @Volatile var backend: FaceBackend = FaceBackend.GEEUIFACE

    @Volatile private var installed = false
    @Volatile private var checkedAt = -1L
    @Volatile private var lastFace = ""
    @Volatile private var lastFaceAt = 0L
    @Volatile private var lastFrontAt = 0L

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

    /** Sends a message to RuxFace. A failure is logged, without crashing the app. */
    private fun send(context: Context, intent: Intent) {
        try {
            context.sendBroadcast(intent.setPackage(RuxFaceProtocol.PACKAGE))
        } catch (e: Exception) {
            Log.e(TAG, "broadcast ${intent.action} failed", e)
        }
    }
}
