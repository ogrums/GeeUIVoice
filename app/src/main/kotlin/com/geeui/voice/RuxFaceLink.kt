/** Lien concret avec l'application RuxFace : savoir si elle est là, changer de visage, ouvrir la bouche, la mettre devant. */
package com.geeui.voice

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import com.geeui.voice.bus.FaceBackend
import com.geeui.voice.bus.RuxFaceProtocol

/** Pilote RuxFace depuis GeeUIVoice. Si RuxFace n'est pas installé, tout reste comme avant (vidéos GeeUIFace). On vérifie sa présence au plus toutes les 10 secondes. */
object RuxFaceLink {
    private const val TAG = "GeeUIVoiceRux"

    @Volatile var backend: FaceBackend = FaceBackend.GEEUIFACE

    @Volatile private var installed = false
    @Volatile private var checkedAt = -1L
    @Volatile private var lastFace = ""
    @Volatile private var lastFaceAt = 0L
    @Volatile private var lastFrontAt = 0L

    /** Vrai si le réglage choisit RuxFace et que l'application est bien installée. */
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

    /** Demande à RuxFace d'afficher ce visage (et le renvoie de temps en temps, au cas où l'application aurait été relancée). */
    fun face(context: Context, id: String) {
        if (id.isBlank()) return
        val now = SystemClock.elapsedRealtime()
        if (id == lastFace && now - lastFaceAt < RuxFaceProtocol.RESEND_MS) return
        val changed = id != lastFace
        lastFace = id; lastFaceAt = now
        send(context, Intent(RuxFaceProtocol.ACTION_STATE).putExtra("face", id))
        if (changed) EventLog.add("ruxface face $id")
    }

    /** Envoie le volume de la voix, pour ouvrir la bouche plus ou moins. */
    fun level(context: Context, level: Float, holdMs: Int = RuxFaceProtocol.LEVEL_HOLD_MS) {
        send(context, Intent(RuxFaceProtocol.ACTION_LEVEL).putExtra("level", level.coerceIn(0f, 1f)).putExtra("hold", holdMs))
    }

    /** Envoie un réglage détaillé (yeux, bouche, une petite action). */
    fun params(context: Context, json: String) {
        send(context, Intent(RuxFaceProtocol.ACTION_PARAMS).putExtra("json", json))
        EventLog.add("ruxface params $json")
    }

    /** Met RuxFace au premier plan. Au plus toutes les 4 secondes, sauf demande forcée (au démarrage). */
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

    /** Envoie un message à RuxFace. Un échec est noté, sans faire planter l'application. */
    private fun send(context: Context, intent: Intent) {
        try {
            context.sendBroadcast(intent.setPackage(RuxFaceProtocol.PACKAGE))
        } catch (e: Exception) {
            Log.e(TAG, "broadcast ${intent.action} failed", e)
        }
    }
}
