/** Starts a microphone probe, through a test command. */
package com.geeui.voice

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import java.io.File

/** Test entry point to measure the microphone (volume, silence, source) and write a report. */
class TestMicReceiver : BroadcastReceiver() {
    /** Starts the probe and writes the result into a planned folder. */
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != MicProbe.ACTION) return
        val outDir = context.getExternalFilesDir("voicetest") ?: context.cacheDir
        outDir.mkdirs()
        val loop = VoiceService.loopOrNull()
        if (loop == null) {
            Log.w(MicProbe.TAG, "TEST_MIC: service ou boucle inactive")
            val result = File(outDir, "mic-test.json")
            result.writeText("{\"error\":\"service ou boucle inactive\"}\n")
            MicProbe.publish(result)
            val status = File(outDir, "status.txt")
            status.writeText("error\n")
            MicProbe.publish(status)
            return
        }
        Log.i(MicProbe.TAG, "TEST_MIC start")
        loop.enqueueMicProbe(outDir)
    }
}
