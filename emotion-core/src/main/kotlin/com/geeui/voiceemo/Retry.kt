/** Réessaie une action quelques fois en cas d'échec, en attendant un peu plus à chaque essai. */
package com.geeui.voiceemo

/** Relance limitée : par défaut 3 essais, 200 ms d'attente au premier échec, puis le double, plafonné à 2 secondes. */
object Retry {
    /** Nombre d'essais par défaut (3). */
    const val ATTEMPTS = 3
    /** Attente après le premier échec, en millisecondes (200). */
    const val FIRST_MS = 200L
    /** Attente maximale entre deux essais (2 secondes). */
    const val CAP_MS = 2_000L

    /** Exécute le travail demandé. En cas d'échec, attend puis réessaie, jusqu'au nombre d'essais prévu. Au dernier échec, l'erreur est renvoyée. */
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
