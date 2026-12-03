/** Measures the wait before the first word of a reply, without changing the rest of the chat. */
package com.geeui.voice.engine

/** Wraps a chat to record the start time and the first-word time, plus the raw reply (tags included). The voice session still talks to it like a normal chat. */
class TimingChat(
    private val inner: Chat,
    private val now: () -> Long = { System.currentTimeMillis() },
) : Chat, StreamingChat {
    /** The moment the chat call started. */
    var chatStartedAt: Long? = null
        private set
    /** The moment the first non-empty word arrived. */
    var firstTokenAt: Long? = null
        private set
    private val rawBuf = StringBuilder()
    /** The full reply as it arrived, including the tags. */
    val raw: String get() = rawBuf.toString()

    /** Clears the timestamps and the raw text, before a new turn. */
    fun reset() {
        chatStartedAt = null
        firstTokenAt = null
        rawBuf.clear()
    }

    /** Delay in milliseconds between the start of the call and the first word. */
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

    /** Records the time of the first non-empty piece of text. */
    private fun mark(piece: String) {
        if (firstTokenAt == null && piece.isNotEmpty()) firstTokenAt = now()
    }
}
