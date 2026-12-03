/** Déclenche l'affichage d'un visage de test, par une commande de test. */
package com.geeui.voice

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/** Point d'entrée de test pour afficher un visage donné (code hNNNN), sans parler. */
class TestFaceReceiver : BroadcastReceiver() {
    /** Lit le visage demandé et demande à la boucle de l'afficher. */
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
