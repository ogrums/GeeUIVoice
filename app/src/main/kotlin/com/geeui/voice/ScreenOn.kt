/** Allume l'écran et ramène au premier plan l'écran du visage (RuxFace ou l'écran de l'application). */
package com.geeui.voice

import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.util.Log

/** Allume l'écran s'il était éteint, et ramène devant l'écran utile. En mode RuxFace, c'est RuxFace que l'on met devant ; sinon, l'écran de GeeUIVoice. L'extinction de l'écran sombre du robot est demandée à part. */
class ScreenOn(private val context: Context) {
    private var lock: PowerManager.WakeLock? = null

    @Suppress("DEPRECATION")
    /** Réveille l'écran un court instant si besoin. */
    fun turnOn() {
        try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            val flags = PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                PowerManager.ACQUIRE_CAUSES_WAKEUP or
                PowerManager.ON_AFTER_RELEASE
            val next = pm.newWakeLock(flags, "geeui:hi-rux")
            next.setReferenceCounted(false)
            next.acquire(15_000L)
            lock?.let { if (it.isHeld) it.release() }
            lock = next
        } catch (e: Exception) {
            Log.e(TAG, "wake lock failed", e)
        }
        bringToFront()
    }

    /** Met devant l'écran du visage, et allume l'écran s'il était éteint. */
    fun bringToFront() {
        if (RuxFaceLink.active(context)) {
            RuxFaceLink.front(context)
            return
        }
        try {
            val launch = Intent(context, VoiceActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            context.startActivity(launch)
        } catch (e: Exception) {
            Log.e(TAG, "start VoiceActivity failed", e)
        }
    }

    /** Vrai si l'écran est allumé et utilisable. */
    fun isInteractive(): Boolean = try {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        pm.isInteractive
    } catch (_: Exception) {
        false
    }

    /** Relâche la demande de garder l'écran allumé. */
    fun release() {
        try {
            lock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {
        }
        lock = null
    }

    private companion object {
        const val TAG = "GeeUIVoice"
    }
}
