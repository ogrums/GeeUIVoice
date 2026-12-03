/** Mesure le temps d'attente avant le premier mot d'une réponse, sans changer le reste de la discussion. */
package com.geeui.voice.engine

/** Entoure une discussion pour noter l'heure du début et celle du premier mot, ainsi que la réponse brute (balises comprises). La session vocale continue de lui parler comme à une discussion normale. */
class TimingChat(
    private val inner: Chat,
    private val now: () -> Long = { System.currentTimeMillis() },
) : Chat, StreamingChat {
    /** Moment où l'appel à la discussion a commencé. */
    var chatStartedAt: Long? = null
        private set
    /** Moment où le premier mot non vide est arrivé. */
    var firstTokenAt: Long? = null
        private set
    private val rawBuf = StringBuilder()
    /** Réponse complète telle qu'elle est arrivée, y compris les balises. */
    val raw: String get() = rawBuf.toString()

    /** Efface les horodatages et le texte brut, avant un nouveau tour. */
    fun reset() {
        chatStartedAt = null
        firstTokenAt = null
        rawBuf.clear()
    }

    /** Délai en millisecondes entre le début de l'appel et le premier mot. */
    fun firstTokenMs(): Long? {
        val start = chatStartedAt ?: return null
        val first = firstTokenAt ?: return null
        return (first - start).coerceAtLeast(0)
    }

    /** Forward a vision photo so the next turn of the inner chat includes it. */
    override fun attachImage(jpeg: ByteArray) = inner.attachImage(jpeg)

    override fun reply(userText: String): String {
        chatStartedAt = now()
        val text = inner.reply(userText)
        mark(text)
        rawBuf.append(text)
        return text
    }

    override fun stream(userText: String, onDelta: (String) -> Unit) {
        chatStartedAt = now()
        if (inner is StreamingChat) {
            inner.stream(userText) { piece ->
                mark(piece)
                rawBuf.append(piece)
                onDelta(piece)
            }
        } else {
            onDelta(reply(userText))
        }
    }

    /** Note l'heure du premier morceau de texte non vide. */
    private fun mark(piece: String) {
        if (firstTokenAt == null && piece.isNotEmpty()) firstTokenAt = now()
    }
}
