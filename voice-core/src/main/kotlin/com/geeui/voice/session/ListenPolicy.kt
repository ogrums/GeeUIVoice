/** Décide quand garder le micro et quand le rendre, et filtre les vrais réveils des faux. */
package com.geeui.voice.session

/** Résultat d'un signal de réveil : accepté ou ignoré, avec la raison, pour le journal. */
data class WakeVerdict(val accepted: Boolean, val reason: String)

/** Façon d'écouter : se réveiller sur le mot-clé, ou garder le micro en permanence. */
enum class ListenMode {
    /** Wake if [callbackAvailable], otherwise continuous VAD. */
    AUTO,
    /** Same as [AUTO] once the callback result is known; prefers wake. */
    WAKE,
    /** Always hold the mic (previous behaviour). */
    CONTINUOUS,
}

/** Dit si le robot doit tenir le micro ou le laisser au service d'origine, et si un signal de réveil est un vrai départ de conversation. */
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

    /** Change le mot de réveil autorisé (Hi RUX, Hey Dobby, ou les deux). */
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

    /** Change le mode d'écoute (auto, mot-clé, ou micro en continu). */
    fun setMode(next: ListenMode) {
        mode = next
        if (!useWake && resolved) {
            holdingMic = true
            deadline = 0L
        } else if (!resolved && mode != ListenMode.CONTINUOUS) {
            holdingMic = false
        }
    }

    /** Signale si le service d'origine peut nous prévenir d'un réveil. Cela fait basculer le mode automatique. */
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

    /** Enregistre un réveil accepté et dit si l'on doit prendre le micro maintenant. */
    fun onWake(at: Long = clock()): Boolean {
        if (!useWake) return false
        holdingMic = true
        deadline = at + idleTimeoutMs
        return true
    }

    /** Note que l'on vient de rendre le micro au service d'origine, pour ignorer un faux réveil qui suivrait tout de suite. */
    fun onLexResumed(at: Long = clock()) {
        lexResumedAt = at
    }

    /** Examine un événement du service d'origine et dit s'il s'agit d'un vrai « Hi RUX », ou d'un signal à ignorer (bip, statut, etc.). */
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

    /** Accepte un réveil local (« Hey Dobby ») et prend le micro. */
    fun acceptLocalWake(at: Long = clock()): WakeVerdict {
        if (!dobbyEnabled) {
            return WakeVerdict(false, "dobby-off")
        }
        if (!onWake(at)) {
            return WakeVerdict(false, "wake-mode-off")
        }
        trimArmed = true
        trimUntil = 0L
        return WakeVerdict(true, "accepted")
    }

    /** Démarre la courte fenêtre pendant laquelle on jette le son (bip système juste après le réveil). */
    fun beginPostWakeTrim(at: Long = clock()) {
        if (!trimArmed) return
        trimArmed = false
        trimUntil = at + POST_WAKE_TRIM_MS
    }

    /** Vrai tant que l'on doit ignorer le son juste après le réveil, et ne pas le donner au détecteur de parole. */
    fun shouldDropFrame(at: Long = clock()): Boolean = trimUntil > 0L && at < trimUntil

    /** Vrai si le message est un simple état d'écoute, pas un réveil. */
    private fun isListeningStatus(data: String): Boolean =
        data.equals("avatar.listening", ignoreCase = true) ||
            data.contains("avatar.listening", ignoreCase = true)

    /** À appeler à la fin d'un tour, pour démarrer le délai avant de rendre le micro. */
    fun onTurnEnded(at: Long = clock()) {
        if (!useWake || !holdingMic) return
        deadline = at + idleTimeoutMs
    }

    /** Appelé régulièrement : si le robot est au repos depuis assez longtemps, rend le micro et renvoie vrai. */
    fun onTick(busy: Boolean = false, at: Long = clock()): Boolean {
        if (busy || !useWake || !holdingMic) return false
        if (at >= deadline && deadline > 0L) {
            holdingMic = false
            deadline = 0L
            return true
        }
        return false
    }

    /** Vrai si l'on doit encore garder le micro (mode continu, ou conversation en cours). */
    fun shouldHoldMic(): Boolean {
        if (!resolved && mode != ListenMode.CONTINUOUS) return false
        if (!useWake) return true
        return holdingMic
    }

    companion object {
        const val DEFAULT_IDLE_MS = 12_000L
        /** Ignore `wakeup_status` after we ourselves resume Lex's audio service. */
        const val POST_RESUME_IGNORE_MS = 2_000L
        /** Durée du son jeté après un réveil (bip système). */
        const val POST_WAKE_TRIM_MS = 350L

        /** Lit le réglage du mode d'écoute (auto, wake, continuous). */
        fun parseMode(raw: String?): ListenMode = when (raw?.trim()?.lowercase()) {
            "wake", "wakeup", "hi-rux", "hirux", "hi_rux" -> ListenMode.WAKE
            "continuous", "continous", "vad", "always" -> ListenMode.CONTINUOUS
            else -> ListenMode.AUTO
        }
    }
}
