package com.geeui.voice

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * adb hooks for the local face gallery (debug APK only, exported there). Needs face_recog=on.
 * The voice enrollment dialogue comes later; this is for the first tests on the robot.
 *
 * adb shell am broadcast -a com.geeui.voice.FACE_ENROLL -n com.geeui.voice/.FaceAdminReceiver --es name John
 * adb shell am broadcast -a com.geeui.voice.FACE_LOOK   -n com.geeui.voice/.FaceAdminReceiver
 * adb shell am broadcast -a com.geeui.voice.FACE_LIST   -n com.geeui.voice/.FaceAdminReceiver
 * adb shell am broadcast -a com.geeui.voice.FACE_FORGET -n com.geeui.voice/.FaceAdminReceiver --es name John
 *
 * Result in logcat (tag GeeUIVoiceTest) and in the event log. Only embeddings are stored.
 */
class FaceAdminReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action !in ACTIONS) return
        val loop = VoiceService.loopOrNull()
        if (loop == null) {
            Log.w(TAG, "$action: service ou boucle inactive")
            return
        }
        val name = intent.getStringExtra("name")?.trim().orEmpty()
        val pending = goAsync()
        Thread({
            val result = try {
                when (action) {
                    ENROLL -> if (name.isEmpty()) "nom manquant (--es name …)" else loop.debugFaceEnroll(name)
                    FORGET -> if (name.isEmpty()) "nom manquant (--es name …)" else loop.debugFaceForget(name)
                    LOOK -> loop.debugFaceLook()
                    else -> loop.debugFaceList()
                }
            } catch (e: Exception) {
                "erreur ${e.javaClass.simpleName}: ${e.message}"
            }
            Log.i(TAG, "$action $name -> $result")
            EventLog.add("face admin ${action.substringAfterLast('.')}: $result")
            pending.finish()
        }, "geeui-face-admin").start()
    }

    companion object {
        private const val TAG = "GeeUIVoiceTest"
        const val ENROLL = "com.geeui.voice.FACE_ENROLL"
        const val FORGET = "com.geeui.voice.FACE_FORGET"
        const val LOOK = "com.geeui.voice.FACE_LOOK"
        const val LIST = "com.geeui.voice.FACE_LIST"
        val ACTIONS = setOf(ENROLL, FORGET, LOOK, LIST)
    }
}
