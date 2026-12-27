/** Decides when to keep the microphone and when to give it back, and filters real wakes from false ones. */
package com.geeui.voice.session

/** Result of a wake signal: accepted or ignored, with the reason, for the log. */
data class WakeVerdict(val accepted: Boolean, val reason: String)

/** How to listen: wake on the keyword, or keep the microphone all the time. */
enum class ListenMode {
    /** Wake if [callbackAvailable], otherwise continuous VAD. */
    AUTO,
    /** Same as [AUTO] once the callback result is known; prefers wake. */
    WAKE,
    /** Always hold the mic (previous behaviour). */
    CONTINUOUS,
}

/** Says whether the robot should hold the microphone or leave it to the original service, and whether a wake signal is a real start of a conversation. */
class ListenPolicy(
    mode: ListenMode = ListenMode.AUTO,
    val idleTimeoutMs: Long = DEFAULT_IDLE_MS,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    var mode: ListenMode = mode
        private set
    var callbackAvailable: Boolean = false
        private set
    var resolved: Boolean = false
        private set
    var holdingMic: Boolean = mode == ListenMode.CONTINUOUS
        private set
    var wakeSource: WakeSource = WakeSource.HIRUX
        private set

    val hiruxEnabled: Boolean get() = wakeSource.usesHirux()
    val dobbyEnabled: Boolean get() = wakeSource.usesDobby()

    /**
     * Use a wake-word path (stock Hi RUX and/or Hey Dobby) instead of
     * continuous VAD. Hi RUX still needs [callbackAvailable]. Hey Dobby
     * does not: it has its own recorder.
     */
    val useWake: Boolean
        get() = when (mode) {
            ListenMode.CONTINUOUS -> false
            ListenMode.WAKE, ListenMode.AUTO -> callbackAvailable || dobbyEnabled
        }

    /** Changes the allowed wake word (Hi RUX, Hey Dobby, or both). */
    fun setWakeSource(next: WakeSource) {
        wakeSource = next
        if (resolved) {
            if (useWake) {
                if (!holdingMic) deadline = 0L
            } else {
                holdingMic = true
                deadline = 0L
            }
        }
    }

    private var deadline: Long = 0L
    /** Last time we sent `start_audio_service` to Lex. */
    private var lexResumedAt: Long = 0L
    /** True after an accepted wake, until [beginPostWakeTrim] starts the clock. */
    private var trimArmed: Boolean = false
    private var trimUntil: Long = 0L

    /** Changes the listen mode (auto, keyword, or continuous microphone). */
    fun setMode(next: ListenMode) {
        mode = next
        if (!useWake && resolved) {
            holdingMic = true
            deadline = 0L
        } else if (!resolved && mode != ListenMode.CONTINUOUS) {
            holdingMic = false
        }
    }

    /** Reports whether the original service can tell us about a wake. This switches the automatic mode. */
    fun onCallbackAvailable(ok: Boolean) {
        callbackAvailable = ok
        resolved = true
        if (useWake) {
            holdingMic = false
            deadline = 0L
        } else {
            holdingMic = true
            deadline = 0L
        }
    }

    /** Records an accepted wake and says whether we should take the microphone now. */
    fun onWake(at: Long = clock()): Boolean {
        if (!useWake) return false
        holdingMic = true
        deadline = at + idleTimeoutMs
        return true
    }

    /** Notes that we just gave the microphone back to the original service, so a false wake that would follow at once is ignored. */
    fun onLexResumed(at: Long = clock()) {
        lexResumedAt = at
    }

    /** Looks at an event from the original service and says whether it is a real “Hi RUX”, or a signal to ignore (beep, status, and so on). */
    fun considerWake(command: String, data: String, at: Long = clock()): WakeVerdict {
        val cmd = command.trim()
        val payload = data.trim()
        val isDoa = cmd.equals("wakeup_doa", ignoreCase = true)
        val isStatus = cmd.equals("wakeup_status", ignoreCase = true)
        if (!isDoa && !isStatus) {
            return WakeVerdict(false, "not-wake")
        }
        if (!hiruxEnabled) {
            return WakeVerdict(false, "hirux-off")
        }
        if (isStatus && !isListeningStatus(payload)) {
            return WakeVerdict(false, payload.ifBlank { "empty-status" })
        }
        if (isStatus && lexResumedAt > 0L && at - lexResumedAt < POST_RESUME_IGNORE_MS) {
            return WakeVerdict(false, "post-resume")
        }
        if (!onWake(at)) {
            return WakeVerdict(false, "wake-mode-off")
        }
        trimArmed = true
        trimUntil = 0L
        return WakeVerdict(true, "accepted")
    }

    /** Accepts a local wake (“Hey Dobby”) and takes the microphone. */
    fun acceptLocalWake(at: Long = clock()): WakeVerdict {
        if (!dobbyEnabled) {
            return WakeVerdict(false, "dobby-off")
        }
        if (!onWake(at)) {
            return WakeVerdict(false, "wake-mode-off")
        }
        // No Lex beep after « Hey Dobby »: nothing to trim. The Dobby recorder was closed at
        // least DOBBY_HANG (500 ms) after the last sound of the phrase, so no echo either.
        // Dropping 350 ms here swallowed the first words of a user who answers the listen face.
        trimArmed = POST_WAKE_TRIM_DOBBY_MS > 0L
        trimUntil = 0L
        return WakeVerdict(true, "accepted")
    }

    /** Starts the short window during which the sound is dropped (the system beep just after the wake). */
    fun beginPostWakeTrim(at: Long = clock()) {
        if (!trimArmed) return
        trimArmed = false
        trimUntil = at + POST_WAKE_TRIM_MS
    }

    /** True while the sound just after the wake must be ignored, and not given to the speech detector. */
    fun shouldDropFrame(at: Long = clock()): Boolean = trimUntil > 0L && at < trimUntil

    /** True if the message is a simple listening status, not a wake. */
    private fun isListeningStatus(data: String): Boolean =
        data.equals("avatar.listening", ignoreCase = true) ||
            data.contains("avatar.listening", ignoreCase = true)

    /** Call this at the end of a turn, to start the delay before giving the microphone back. */
    fun onTurnEnded(at: Long = clock(), holdMs: Long = idleTimeoutMs) {
        if (!useWake || !holdingMic) return
        deadline = at + holdMs
    }

    /**
     * The robot finished speaking its reply. Unlike [onTurnEnded], takes the microphone back if it
     * was already given to Lex: the deadline counted from the wake, so after a long turn the mic
     * could be gone right after the reply. Keeps it [holdMs] from now.
     */
    fun keepAfterReply(holdMs: Long, at: Long = clock()): Boolean {
        if (!useWake || holdMs <= 0L) return false
        holdingMic = true
        deadline = at + holdMs
        return true
    }

    /** Called regularly: if the robot has been at rest long enough, gives the microphone back and returns true. */
    fun onTick(busy: Boolean = false, at: Long = clock()): Boolean {
        if (busy || !useWake || !holdingMic) return false
        if (at >= deadline && deadline > 0L) {
            holdingMic = false
            deadline = 0L
            return true
        }
        return false
    }

    /** True if we should still keep the microphone (continuous mode, or a conversation in progress). */
    fun shouldHoldMic(): Boolean {
        if (!resolved && mode != ListenMode.CONTINUOUS) return false
        if (!useWake) return true
        return holdingMic
    }

    companion object {
        const val DEFAULT_IDLE_MS = 12_000L
        /** Ignore `wakeup_status` after we ourselves resume Lex's audio service. */
        const val POST_RESUME_IGNORE_MS = 2_000L
        /** Duration of the sound dropped after a wake (the system beep). */
        const val POST_WAKE_TRIM_MS = 350L
        /** Same for « Hey Dobby »: no beep, so nothing to drop. */
        const val POST_WAKE_TRIM_DOBBY_MS = 0L

        /** Reads the listen-mode setting (auto, wake, continuous). */
        fun parseMode(raw: String?): ListenMode = when (raw?.trim()?.lowercase()) {
            "wake", "wakeup", "hi-rux", "hirux", "hi_rux" -> ListenMode.WAKE
            "continuous", "continous", "vad", "always" -> ListenMode.CONTINUOUS
            else -> ListenMode.AUTO
        }
    }
}
