package com.geeui.voice.face

/**
 * Spontaneous greeting when a known face is seen at wake time.
 *
 * The camera only looks when the wake word fires, while the person is already asking
 * something. So the greeting is not spoken over them: it waits, and the voice session
 * takes it just before answering ([take]). A person is greeted at most once per [cooldownMs].
 */
class FaceGreeter(
    private val cooldownMs: Long = 30 * 60_000L,
    /** A recognition older than this at answer time is dropped (the person may have left). */
    private val validMs: Long = 30_000L,
) {
    private val lastGreeted = HashMap<String, Long>()
    private var pendingName: String? = null
    private var pendingAt = 0L

    /** Name of the person recognized at the last wake, for the HUD / the sidecar. */
    @Volatile var lastSeen: String = ""
        private set

    @Synchronized
    fun onRecognized(name: String, nowMs: Long) {
        lastSeen = name
        val last = lastGreeted[name]
        if (last != null && nowMs - last < cooldownMs) return
        pendingName = name
        pendingAt = nowMs
    }

    /** Nobody known in front of the camera at this wake. */
    @Synchronized
    fun onNobody() {
        lastSeen = ""
        pendingName = null
    }

    /** The greeting to say now, once, or null. [hour] picks « Bonjour » or « Bonsoir ». */
    @Synchronized
    fun take(nowMs: Long, hour: Int): String? {
        val name = pendingName ?: return null
        pendingName = null
        if (nowMs - pendingAt > validMs) return null
        lastGreeted[name] = nowMs
        return greeting(name, hour)
    }

    companion object {
        fun greeting(name: String, hour: Int): String =
            if (hour in 5..17) "Bonjour $name !" else "Bonsoir $name !"
    }
}
