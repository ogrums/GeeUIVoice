/** Déclenche un tour de test à partir d'un fichier son, par une commande de test. */
package com.geeui.voice

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.geeui.voice.session.WavTestAccess
import com.geeui.voice.session.WavTestResult
import java.io.File

/** Point d'entrée de test : on lui envoie un fichier .wav autorisé, il lance un tour complet (transcription, discussion, parole) sans passer par le micro. Le service doit déjà tourner. Le résultat est écrit dans des fichiers faciles à récupérer. */
class TestWavReceiver : BroadcastReceiver() {
    /** Vérifie le chemin, s'assure que la boucle tourne, puis lance le tour de test. */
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

    /** Écrit un compte rendu d'échec (chemin refusé, service arrêté…) dans les fichiers de résultat. */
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
