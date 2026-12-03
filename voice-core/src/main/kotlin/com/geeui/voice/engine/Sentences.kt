/** Coupe une réponse en phrases, pour commencer à parler avant que tout le texte soit arrivé. */
package com.geeui.voice.engine

/** Découpe le texte au fur et à mesure dès un point, un point d'exclamation, un point d'interrogation ou un retour à la ligne. À la fin, finish rend le reste. */
class SentenceSplitter {
    private val buf = StringBuilder()

    /** Ajoute un morceau de texte et renvoie les phrases déjà complètes, prêtes à être lues. */
    fun push(delta: String): List<String> {
        buf.append(delta)
        val out = ArrayList<String>()
        while (true) {
            val cut = cutAt()
            if (cut < 0) break
            val piece = buf.substring(0, cut + 1).trim()
            buf.delete(0, cut + 1)
            if (piece.isNotEmpty()) out += piece
        }
        return out
    }

    /** Rend ce qui reste dans le tampon une fois la réponse terminée. */
    fun finish(): String {
        val tail = buf.toString().trim()
        buf.clear()
        return tail
    }

    /** Trouve l'endroit où couper (fin de phrase), ou -1 s'il n'y en a pas encore. */
    private fun cutAt(): Int {
        for (i in buf.indices) {
            val c = buf[i]
            if (c == '.' || c == '!' || c == '?' || c == '\n') return i
        }
        return -1
    }
}
