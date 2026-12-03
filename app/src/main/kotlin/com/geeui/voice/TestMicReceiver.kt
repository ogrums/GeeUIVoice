/** Lance une sonde du micro, par une commande de test. */
package com.geeui.voice

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import java.io.File

/** Point d'entrée de test pour mesurer le micro (volume, silence, source) et écrire un compte rendu. */
class TestMicReceiver : BroadcastReceiver() {
    /** Lance la sonde et écrit le résultat dans un dossier prévu. */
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
