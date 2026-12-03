/** Empêche la lumière de l'antenne de rester allumée indéfiniment. */
package com.geeui.voice.bus

/** Rien ne doit laisser la lumière de l'antenne allumée pour toujours. Chaque commande « allumer » ou « éteindre » est notée : le premier allumage démarre le compte à rebours (les allumages répétés ne le prolongent pas), « éteindre » l'arrête. Au repos, une fois le délai dépassé, la boucle éteint la lumière. */
class LightGuard(private val maxOnMs: Long = MAX_ON_MS) {
    @Volatile var onSince = 0L
        private set

    /** Enregistre un allumage ou une extinction. Un nouvel allumage alors qu'elle l'est déjà ne recule pas l'échéance. */
    fun lit(on: Boolean, now: Long) {
        onSince = when {
            !on -> 0L
            onSince == 0L -> now
            else -> onSince
        }
    }

    /** Vrai si la lumière est allumée depuis plus longtemps que le délai maximal. */
    fun expired(now: Long): Boolean = onSince > 0L && now - onSince >= maxOnMs

    companion object {
        /** Durée maximale pendant laquelle l'antenne peut rester allumée au repos (5 minutes). */
        const val MAX_ON_MS = 5 * 60_000L
    }
}

/** État de l'antenne partagé entre celui qui envoie les commandes et celui qui surveille le délai. */
object AntennaLight {
    /** Le garde-fou utilisé partout dans l'application. */
    val guard = LightGuard()
}

/** Lumière violette « un résultat Hermes attend ». Elle s'allume quelques minutes quand un nouveau résultat arrive, puis s'éteint même s'il n'est pas encore lu (avant, elle pouvait rester allumée des jours). Si le sidecar est injoignable, elle s'éteint sans oublier ce qui a déjà été signalé. */
class HermesLight(private val holdMs: Long = LightGuard.MAX_ON_MS) {
    private var notified = 0
    private var until = 0L

    /** Dit si l'antenne doit être allumée maintenant, d'après le nombre de résultats non lus et l'heure. */
    fun want(unread: Int?, now: Long): Boolean {
        if (unread == null) return false
        if (unread > notified) until = now + holdMs
        notified = unread
        return unread > 0 && now < until
    }
}
