/** Historique des visages montrés pendant un tour, pour les comptes rendus de test. */
package com.geeui.voice.session

import com.geeui.voice.bus.IDLE_FACE

/** Un changement de visage, avec l'heure (en millisecondes depuis 1970). */
data class FaceEvent(val face: String, val atMs: Long) {
    /** Écrit cet événement sous une forme facile à relire dans un fichier de résultat. */
    fun toJson(): String = """{"face":${q(face)},"at_ms":$atMs}"""
}

/** Visage d'émotion montré pendant que le robot parlait : le dernier visage qui n'est pas le repos, avant le retour au calme. Un tour sans émotion renvoie le visage de repos. */
fun faceDuringSpeech(events: List<FaceEvent>): String =
    events.lastOrNull { it.face.isNotBlank() && it.face != IDLE_FACE }?.face
        ?: events.lastOrNull { it.face.isNotBlank() }?.face.orEmpty()
