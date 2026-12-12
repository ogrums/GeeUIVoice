/** Triggers a test turn from a sound file, through a test command. */
package com.geeui.voice

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.geeui.voice.session.WavTestAccess
import com.geeui.voice.session.WavTestResult
import java.io.File

/** Test entry point: it is given an allowed .wav file, and it runs a full turn (transcription, chat, speech) without going through the microphone. The service must already be running. The result is written to files that are easy to retrieve. */
class TestWavReceiver : BroadcastReceiver() {
    /** Checks the path, makes sure the loop is running, then starts the test turn. */
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != WavTestAccess.ACTION) return
        val path = intent.getStringExtra("path")?.trim().orEmpty()
        val outDir = context.getExternalFilesDir("voicetest") ?: context.cacheDir
        outDir.mkdirs()
        if (!WavTestAccess.allowedPath(path)) {
            writeFail(outDir, path, "chemin refusé")
            return
        }
        val loop = VoiceService.loopOrNull()
        if (loop == null) {
            writeFail(outDir, path, "service ou boucle inactive : démarrez d'abord GeeUIVoice (START)")
            return
        }
        Log.i("GeeUIVoiceTest", "TEST_WAV path=$path")
        loop.enqueueWavTest(path, outDir)
    }

    /** Writes a failure report (path refused, service stopped, and so on) into the result files. */
    private fun writeFail(outDir: File, path: String, error: String) {
        Log.w("GeeUIVoiceTest", error)
        val resultFile = File(outDir, "result.json")
        resultFile.writeText(WavTestResult.fail(path, error).toJson())
        resultFile.setReadable(true, false)
        val statusFile = File(outDir, "status.txt")
        statusFile.writeText("error\n")
        statusFile.setReadable(true, false)
        try {
            val mirror = File("/data/local/tmp/geeui")
            if (mirror.isDirectory || mirror.mkdirs()) {
                resultFile.copyTo(File(mirror, "result.json"), overwrite = true).setReadable(true, false)
                statusFile.copyTo(File(mirror, "status.txt"), overwrite = true).setReadable(true, false)
            }
        } catch (_: Exception) {
        }
    }
}
