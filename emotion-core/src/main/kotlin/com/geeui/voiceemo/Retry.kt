/** Retries an action a few times on failure, waiting a little longer after each try. */
package com.geeui.voiceemo

/** Limited retry: by default 3 attempts, 200 ms wait after the first failure, then double, capped at 2 seconds. */
object Retry {
    /** Default number of attempts (3). */
    const val ATTEMPTS = 3
    /** Wait after the first failure, in milliseconds (200). */
    const val FIRST_MS = 200L
    /** Maximum wait between attempts (2 seconds). */
    const val CAP_MS = 2_000L

    /** Runs the requested work. On failure, it waits and tries again, up to the planned number of attempts. On the last failure, the error is returned. */
    fun <T> run(attempts: Int = ATTEMPTS, firstMs: Long = FIRST_MS, block: () -> T): T {
        var wait = firstMs
        var last: Exception? = null
        repeat(attempts.coerceAtLeast(1)) { n ->
            try {
                return block()
            } catch (e: Exception) {
                last = e
                if (n == attempts - 1) throw e
                Thread.sleep(wait)
                wait = (wait * 2).coerceAtMost(CAP_MS)
            }
        }
        throw last ?: IllegalStateException("retry failed")
    }
}
