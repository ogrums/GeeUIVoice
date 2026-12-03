/** Triggers the display of a test face, through a test command. */
package com.geeui.voice

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/** Test entry point to show a given face (hNNNN code), without speaking. */
class TestFaceReceiver : BroadcastReceiver() {
    /** Reads the requested face and asks the loop to show it. */
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val face = intent.getStringExtra("face")?.trim().orEmpty()
        val loop = VoiceService.loopOrNull()
        if (loop == null) {
            Log.w("GeeUIVoiceTest", "TEST_FACE: service ou boucle inactive")
            return
        }
        Log.i("GeeUIVoiceTest", "TEST_FACE face=$face")
        loop.debugShowFace(face)
    }

    companion object {
        const val ACTION = "com.geeui.voice.TEST_FACE"
    }
}
