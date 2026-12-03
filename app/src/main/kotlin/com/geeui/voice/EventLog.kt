/** Small log of important events (wake, face, errors), written to an app file. */
package com.geeui.voice

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Shared log: one line per important event, with the time, to reread what happened on the robot. */
object EventLog {
    private const val TAG = "GeeUIVoiceTest"
    private const val MAX_BYTES = 256 * 1024L
    @Volatile private var file: File? = null
    // UTC on purpose: the app process here reports a China time zone while the system shows Paris.
    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss.SSS'Z'", Locale.ROOT).apply {
        timeZone = java.util.TimeZone.getTimeZone("UTC")
    }

    /** Prepares the log file in the app folder. Call this at startup. */
    fun init(context: Context) {
        if (file == null) file = File(context.filesDir, "events.log")
    }

    /** Adds a dated line to the log and also prints it in the technical traces. */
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
