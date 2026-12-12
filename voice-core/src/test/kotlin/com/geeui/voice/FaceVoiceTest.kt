package com.geeui.voice

import com.geeui.voice.bus.RecordingBus
import com.geeui.voice.engine.FixedChat
import com.geeui.voice.engine.TextToSpeech
import com.geeui.voice.face.FaceDesk
import com.geeui.voice.face.FaceTiming
import com.geeui.voice.face.FaceVoice
import com.geeui.voice.face.Yuv
import com.geeui.voice.session.VoiceSession
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FaceVoiceTest {
    private class Desk(
        var recentName: String? = null,
        var inFront: String? = null,
        var samples: Int = 3,
    ) : FaceDesk {
        val enrolled = mutableListOf<String>()
        val forgotten = mutableListOf<String>()
        override fun recent() = recentName
        override fun whoIsThere() = inFront
        override fun enroll(name: String): Int {
            enrolled += name
            return samples
        }
        override fun forget(name: String): Boolean {
            forgotten += name
            return true
        }
    }

    private class Spoken : TextToSpeech {
        val lines = mutableListOf<String>()
        override fun speak(text: String, language: String) {
            lines += text
        }
        override fun stop() = Unit
    }

    @Test
    fun intents() {
        assertEquals(FaceVoice.Intent.ENROLL, FaceVoice.intent("Retiens mon visage"))
        assertEquals(FaceVoice.Intent.ENROLL, FaceVoice.intent("Rux, mémorise ma tête s'il te plaît"))
        assertEquals(FaceVoice.Intent.ENROLL, FaceVoice.intent("souviens-toi de mon visage"))
        assertEquals(FaceVoice.Intent.FORGET, FaceVoice.intent("Oublie mon visage !"))
        assertEquals(FaceVoice.Intent.FORGET, FaceVoice.intent("efface ma figure"))
        assertEquals(FaceVoice.Intent.WHO, FaceVoice.intent("Est-ce que tu me reconnais ?"))
        assertEquals(FaceVoice.Intent.WHO, FaceVoice.intent("qui suis-je"))
        assertNull(FaceVoice.intent("quelle heure est-il"))
        assertNull(FaceVoice.intent("retiens que j'ai rendez-vous demain"))
        assertNull(FaceVoice.intent("lave-toi le visage"))
    }

    @Test
    fun names() {
        assertEquals("John", FaceVoice.nameIn("retiens mon visage, je m'appelle john"))
        assertEquals("Marie Claire", FaceVoice.nameIn("Moi c'est Marie Claire."))
        assertEquals("Jean-Pierre", FaceVoice.nameIn("je m’appelle jean-pierre"))
        assertNull(FaceVoice.nameIn("retiens mon visage"))
        assertEquals("John", FaceVoice.bareName("John."))
        assertEquals("John", FaceVoice.bareName("c'est John"))
        assertNull(FaceVoice.bareName("je ne sais pas trop quoi dire"))
        assertNull(FaceVoice.bareName("oui"))
        assertNull(FaceVoice.cleanName("inconnu"))
    }

    @Test
    fun enrollUsesNameFromPhraseThenFaceThenVoice() {
        val desk = Desk(recentName = "John")
        val voice = FaceVoice(desk)
        val pre = mutableListOf<String>()
        assertEquals("C'est noté, Léa. Je te reconnaîtrai.", voice.handle("retiens mon visage, je m'appelle Léa", "John") { pre += it })
        assertEquals(listOf("Regarde-moi sans bouger, Léa."), pre)
        voice.handle("retiens mon visage", "Paul")
        desk.recentName = null
        voice.handle("retiens mon visage", "Paul")
        assertEquals(listOf("Léa", "John", "Paul"), desk.enrolled)
    }

    @Test
    fun enrollAsksTheNameWhenUnknown() {
        var t = 1_000L
        val desk = Desk()
        val voice = FaceVoice(desk) { t }
        assertEquals(FaceVoice.ASK_NAME, voice.handle("retiens mon visage"))
        t += 5_000
        assertEquals("C'est noté, John. Je te reconnaîtrai.", voice.handle("John."))
        assertEquals(listOf("John"), desk.enrolled)
        // Too late: the answer is an ordinary turn.
        assertEquals(FaceVoice.ASK_NAME, voice.handle("retiens mon visage"))
        t += FaceVoice.ASK_MS + 1
        assertNull(voice.handle("John"))
        // Cancel.
        voice.handle("retiens mon visage")
        assertEquals(FaceVoice.CANCELLED, voice.handle("non laisse tomber"))
        assertEquals(1, desk.enrolled.size)
    }

    @Test
    fun theMicStaysOpenForTheNameAndTheAnswerIsTheName() {
        var t = 1_000L
        val desk = Desk()
        val voice = FaceVoice(desk) { t }
        assertFalse(voice.asking)
        voice.handle("retiens mon visage")
        assertTrue(voice.asking, "the loop keeps the mic open while the name is awaited")
        // Long question + answer: the window restarts when the mic reopens.
        t += 15_000
        voice.listening()
        t += 15_000
        assertTrue(voice.asking)
        assertEquals("C'est noté, Bob. Je te reconnaîtrai.", voice.handle("Bob"))
        assertFalse(voice.asking)
        assertEquals(listOf("Bob"), desk.enrolled)
    }

    @Test
    fun aBadlyHeardNameIsAskedAgainOnceThenDropped() {
        val desk = Desk()
        val voice = FaceVoice(desk) { 1_000L }
        voice.handle("retiens mon visage")
        assertEquals(FaceVoice.ASK_AGAIN, voice.handle("Tu m'en raccadais ?"))
        assertTrue(voice.asking)
        assertEquals(FaceVoice.NO_NAME, voice.handle("hum je ne sais pas"))
        assertFalse(voice.asking)
        assertTrue(desk.enrolled.isEmpty())
        voice.handle("retiens mon visage")
        assertEquals(FaceVoice.ASK_AGAIN, voice.handle("euh"))
        assertEquals(FaceVoice.CANCELLED, voice.handle("annule"))
        assertFalse(voice.asking)
    }

    @Test
    fun theNameCanFollowThePhraseOrAnotherFacePhraseIsNotTakenForAName() {
        val desk = Desk()
        val voice = FaceVoice(desk) { 1_000L }
        assertEquals("C'est noté, Bob. Je te reconnaîtrai.", voice.handle("Retiens mon visage. Bob."))
        assertEquals("C'est noté, Léa. Je te reconnaîtrai.", voice.handle("retiens mon visage, je suis Léa"))
        assertEquals(FaceVoice.ASK_NAME, voice.handle("retiens mon visage s'il te plaît"))
        assertEquals(FaceVoice.UNKNOWN_FACE, voice.handle("tu me reconnais ?"))
        assertEquals(listOf("Bob", "Léa"), desk.enrolled)
        assertNull(FaceVoice.nameAfterEnroll("retiens mon visage merci"))
    }

    @Test
    fun sessionKeepsAskingUntilTheNameArrives() {
        val tts = Spoken()
        val voice = FaceVoice(Desk())
        val session = VoiceSession(
            RecordingBus(), tts, FixedChat(), pause = {}, faces = voice, speaker = { "" },
        )
        assertFalse(session.awaitsAnswer())
        session.onUserText("retiens mon visage")
        assertTrue(session.awaitsAnswer())
        session.answerWindowOpened()
        assertTrue(session.awaitsAnswer())
        session.onUserText("John")
        assertFalse(session.awaitsAnswer())
    }

    @Test
    fun enrollWithoutFaceSaysSo() {
        val voice = FaceVoice(Desk(samples = 0))
        assertEquals(FaceVoice.NO_FACE, voice.handle("retiens mon visage", "John"))
    }

    @Test
    fun forgetOnlyTheFaceInFront() {
        val desk = Desk(inFront = null, recentName = null)
        val voice = FaceVoice(desk)
        assertEquals(FaceVoice.NOTHING_TO_FORGET, voice.handle("oublie mon visage", "John"))
        assertTrue(desk.forgotten.isEmpty(), "the voice name alone never forgets a face")
        desk.inFront = "John"
        assertEquals("C'est fait, John, j'ai oublié ton visage.", voice.handle("oublie mon visage"))
        assertEquals(listOf("John"), desk.forgotten)
    }

    @Test
    fun whoAmI() {
        assertEquals("Oui, tu es John.", FaceVoice(Desk(recentName = "John")).handle("tu me reconnais ?"))
        assertEquals(FaceVoice.UNKNOWN_FACE, FaceVoice(Desk()).handle("tu me reconnais ?"))
    }

    @Test
    fun sessionHandlesFacePhrasesWithoutTheLlm() {
        val tts = Spoken()
        val desk = Desk(recentName = "John")
        val session = VoiceSession(
            RecordingBus(),
            tts,
            FixedChat(),
            pause = {},
            faces = FaceVoice(desk),
            speaker = { "" },
        )
        session.onUserText("retiens mon visage")
        assertEquals(listOf("Regarde-moi sans bouger, John.", "C'est noté, John. Je te reconnaîtrai."), tts.lines)
        assertFalse(tts.lines.any { it.contains("Tu as dit") })
        session.onUserText("quelle heure est-il")
        assertTrue(tts.lines.last().contains("Tu as dit"))
    }

    @Test
    fun yuvToArgb() {
        // 4×2 image, pixel stride 2 (interleaved chroma), row stride with padding.
        val w = 4
        val h = 2
        val y = byteArrayOf(0, 128.toByte(), 255.toByte(), 76, 0, 0, 0, 0, 0, 0)
        val yRow = 5
        // Chroma for 2×1 blocks: (gray), (red: Cb=85, Cr=255).
        val u = byteArrayOf(128.toByte(), 0, 85, 0)
        val v = byteArrayOf(128.toByte(), 0, 255.toByte(), 0)
        val out = Yuv.toArgb(w, h, y, yRow, u, v, uvRowStride = 4, uvPixelStride = 2)
        assertEquals(0xFF000000.toInt(), out[0])
        assertEquals(0xFF808080.toInt(), out[1])
        val red = out[3]
        assertTrue((red shr 16 and 0xFF) > 230 && (red shr 8 and 0xFF) < 20 && (red and 0xFF) < 20, "red: ${Integer.toHexString(red)}")
    }

    @Test
    fun timingSummary() {
        val cold = FaceTiming(openMs = 310, sessionMs = 120, firstFrameMs = 90, frameMs = 160, frames = 3, convertMs = 18, detectMs = 30, embedMs = 9, totalMs = 650)
        assertEquals(
            "temps visage : ouverture 310 ms, session 120 ms, 1re image 90 ms, image gardée 160 ms (3 images), conversion 18 ms, détection 30 ms, empreinte 9 ms, total 650 ms",
            cold.summary(),
        )
        assertTrue(FaceTiming(warm = true, frameMs = 30, frames = 1).summary().startsWith("temps visage : caméra déjà ouverte"))
    }

    @Test
    fun placeholderRepliesAreNeverSpokenAloud() {
        for (raw in listOf("(empty)", " (Empty). ", "[empty]", "None", "n/a")) {
            val tts = Spoken()
            val session = VoiceSession(RecordingBus(), tts, object : com.geeui.voice.engine.Chat {
                override fun reply(userText: String) = raw
            }, pause = {})
            session.onUserText("quelle heure est-il")
            assertEquals(listOf(VoiceSession.NO_ANSWER), tts.lines, "reply «$raw»")
        }
        // A real reply that merely contains the word stays untouched.
        val tts = Spoken()
        VoiceSession(RecordingBus(), tts, object : com.geeui.voice.engine.Chat {
            override fun reply(userText: String) = "Le verre est empty ? Non, il est plein."
        }, pause = {}).onUserText("et le verre")
        assertTrue(tts.lines.single().contains("plein"))
    }
}
