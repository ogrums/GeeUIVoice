/** Contracts for interchangeable parts: wake word, transcription, voice, and chat. None of them calls a manufacturer cloud service. */
package com.geeui.voice.engine

/** Listens for the wake word. It can be replaced by another implementation, or by an empty one for tests. */
interface WakeWord {
    /** Starts listening. Calls onWake when the wake word is heard. */
    fun start(onWake: () -> Unit)
    /** Stops the current listening or playback. */
    fun stop()
}

/** Turns a recording into text. */
interface SpeechToText {
    /** Transcribes a sound. When it comes from the voice loop, it is already a small WAV file. */
    fun transcribe(pcm16le: ByteArray, sampleRate: Int): String
}

/** Speaks a text aloud. */
interface TextToSpeech {
    /** Says this text in this language. */
    fun speak(text: String, language: String)
    /** Stops the current listening or playback. */
    fun stop()

    /** Action to run when the sound really starts coming out, not only when the file is received. */
    fun whenAudible(action: (() -> Unit)?) {}
}

/** A voice that also keeps the last audio file, so the Android player can play it. */
interface ClipTts : TextToSpeech {
    /** Last sound produced, still available to be played. */
    val lastAudio: ByteArray

    /** True if the server already applied the emotion speed: the player on the robot must not apply it again. */
    val speedApplied: Boolean get() = false
}

/** Produces a written reply to a user sentence. */
interface Chat {
    /** Returns the reply to this sentence. */
    fun reply(userText: String): String

    /** Attaches a photo to the next question only (vision on request). Ignored if the chat does not handle images. */
    fun attachImage(jpeg: ByteArray) {}
}

/** Chat that sends the reply as it arrives, so speaking can start before the text is finished. */
interface StreamingChat : Chat {
    /** Asks for a reply and calls onDelta for each piece of text received. */
    fun stream(userText: String, onDelta: (String) -> Unit)
}

/** Fake wake word for tests: it listens to nothing. */
class NoWake : WakeWord {
    /** Starts listening. Calls onWake when the wake word is heard. */
    override fun start(onWake: () -> Unit) = Unit
    /** Stops the current listening or playback. */
    override fun stop() = Unit
}

/** Fake transcription for tests: it always returns empty text. */
class NoStt : SpeechToText {
    /** Transcribes a sound. When it comes from the voice loop, it is already a small WAV file. */
    override fun transcribe(pcm16le: ByteArray, sampleRate: Int): String = ""
}

/** Fake voice for tests: it makes no sound, it just remembers the texts that were requested. */
class EchoTts : TextToSpeech {
    /** Texts that should have been spoken, for test checks. */
    val spoken = mutableListOf<String>()
    /** Says this text in this language. */
    override fun speak(text: String, language: String) {
        spoken += "$language:$text"
    }
    /** Stops the current listening or playback. */
    override fun stop() = Unit
}

/** Fake chat: it repeats the user’s sentence, with no real model. */
class FixedChat : Chat {
    /** Returns the reply to this sentence. */
    override fun reply(userText: String): String =
        "Je n'ai pas encore de modèle. Tu as dit : $userText"
}

/** Picks the largest photo size that does not exceed the maximum width (otherwise the smallest): sharp enough to read a page, light enough to send. */
fun pickJpegSize(sizes: List<Pair<Int, Int>>, maxWidth: Int): Pair<Int, Int>? =
    sizes.filter { it.first <= maxWidth }.maxByOrNull { it.first * it.second } ?: sizes.minByOrNull { it.first * it.second }
