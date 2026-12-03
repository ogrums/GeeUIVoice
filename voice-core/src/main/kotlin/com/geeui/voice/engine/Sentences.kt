/** Splits a reply into sentences, so speaking can start before all of the text has arrived. */
package com.geeui.voice.engine

/** Cuts the text as it arrives at a period, an exclamation mark, a question mark, or a line break. At the end, finish returns the remainder. */
class SentenceSplitter {
    private val buf = StringBuilder()

    /** Adds a piece of text and returns the sentences already complete, ready to be spoken. */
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

    /** Returns whatever is left in the buffer once the reply is finished. */
    fun finish(): String {
        val tail = buf.toString().trim()
        buf.clear()
        return tail
    }

    /** Finds where to cut (end of a sentence), or -1 if there is none yet. */
    private fun cutAt(): Int {
        for (i in buf.indices) {
            val c = buf[i]
            if (c == '.' || c == '!' || c == '?' || c == '\n') return i
        }
        return -1
    }
}
