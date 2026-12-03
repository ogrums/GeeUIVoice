/** Stops the antenna light from staying on forever. */
package com.geeui.voice.bus

/** Nothing should leave the antenna light on forever. Every “on” or “off” command is recorded: the first time it turns on starts the countdown (repeat “on” commands do not extend it), and “off” stops it. At rest, once the delay has passed, the loop turns the light off. */
class LightGuard(private val maxOnMs: Long = MAX_ON_MS) {
    @Volatile var onSince = 0L
        private set

    /** Records a turn-on or a turn-off. A new “on” while it is already on does not push the deadline back. */
    fun lit(on: Boolean, now: Long) {
        onSince = when {
            !on -> 0L
            onSince == 0L -> now
            else -> onSince
        }
    }

    /** True if the light has been on longer than the maximum delay. */
    fun expired(now: Long): Boolean = onSince > 0L && now - onSince >= maxOnMs

    companion object {
        /** Maximum time the antenna may stay on at rest (5 minutes). */
        const val MAX_ON_MS = 5 * 60_000L
    }
}

/** Antenna state shared between the code that sends commands and the code that watches the deadline. */
object AntennaLight {
    /** The guard used everywhere in the app. */
    val guard = LightGuard()
}

/** Purple light meaning “a Hermes result is waiting”. It turns on for a few minutes when a new result arrives, then turns off even if the result has not been read yet (before, it could stay on for days). If the sidecar is unreachable, it turns off without forgetting what was already reported. */
class HermesLight(private val holdMs: Long = LightGuard.MAX_ON_MS) {
    private var notified = 0
    private var until = 0L

    /** Says whether the antenna should be on now, from the number of unread results and the time. */
    fun want(unread: Int?, now: Long): Boolean {
        if (unread == null) return false
        if (unread > notified) until = now + holdMs
        notified = unread
        return unread > 0 && now < until
    }
}
