/** Turns the screen on and brings the face screen to the front (RuxFace or the app screen). */
package com.geeui.voice

import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.util.Log

/** Turns the screen on if it was off, and brings the useful screen to the front. In RuxFace mode, RuxFace is brought forward; otherwise, the GeeUIVoice screen. Turning off the robot’s dark screen is requested separately. */
class ScreenOn(private val context: Context) {
    private var lock: PowerManager.WakeLock? = null

    @Suppress("DEPRECATION")
    /** Wakes the screen briefly if needed. */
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

    /** Brings the face screen to the front, and turns the screen on if it was off. */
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

    /** True if the screen is on and usable. */
    fun isInteractive(): Boolean = try {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        pm.isInteractive
    } catch (_: Exception) {
        false
    }

    /** Releases the request to keep the screen on. */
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
