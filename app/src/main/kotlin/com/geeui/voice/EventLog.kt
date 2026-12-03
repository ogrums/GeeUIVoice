/** Petit journal des événements importants (réveil, visage, erreurs), écrit dans un fichier de l'application. */
package com.geeui.voice

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Journal partagé : une ligne par événement important, avec l'heure, pour relire ce qui s'est passé sur le robot. */
object EventLog {
    private const val TAG = "GeeUIVoiceTest"
    private const val MAX_BYTES = 256 * 1024L
    @Volatile private var file: File? = null
    // UTC on purpose: the app process here reports a China time zone while the system shows Paris.
    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss.SSS'Z'", Locale.ROOT).apply {
        timeZone = java.util.TimeZone.getTimeZone("UTC")
    }

    /** Prépare le fichier de journal dans le dossier de l'application. À appeler au démarrage. */
    fun init(context: Context) {
        if (file == null) file = File(context.filesDir, "events.log")
    }

    /** Ajoute une ligne datée au journal et l'affiche aussi dans les traces techniques. */
    fun add(message: String) {
        Log.i(TAG, message)
        val f = file ?: return
        try {
            synchronized(this) {
                if (f.length() > MAX_BYTES) {
                    val old = File(f.parentFile, "events.1.log")
                    old.delete()
                    f.renameTo(old)
                }
                f.appendText("${fmt.format(Date())} $message\n")
            }
        } catch (_: Exception) {
        }
    }
}
