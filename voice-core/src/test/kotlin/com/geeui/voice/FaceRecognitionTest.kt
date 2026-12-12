package com.geeui.voice

import com.geeui.voice.bus.RecordingBus
import com.geeui.voice.engine.FixedChat
import com.geeui.voice.engine.TextToSpeech
import com.geeui.voice.face.FaceAlign
import com.geeui.voice.face.FaceGreeter
import com.geeui.voice.face.FaceMath
import com.geeui.voice.face.FaceStore
import com.geeui.voice.face.Letterbox
import com.geeui.voice.face.YuNetDecoder
import com.geeui.voice.session.VoiceSession
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FaceRecognitionTest {
    private fun near(expected: Float, actual: Float, tol: Float) =
        assertTrue(abs(expected - actual) <= tol, "expected $expected ± $tol, got $actual")

    /** Raw float32 outputs of yunet320_fp.rknn on the robot NPU (runtime 1.4.0), test image 320x320. */
    private fun robotOutputs(): List<FloatArray> = (0 until 12).map { k ->
        val bytes = javaClass.getResourceAsStream("/face/yunet320_out$k.f32")!!.readBytes()
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        FloatArray(bytes.size / 4) { buf.getFloat() }
    }

    @Test
    fun decodesTheFaceSeenOnTheRobotNpu() {
        val faces = YuNetDecoder().decode(robotOutputs())
        // The LFW photo also shows part of a second person on the left (score 0.86): two faces after NMS.
        assertEquals(2, faces.size)
        val f = faces[0]
        assertTrue(faces[1].x < f.x && faces[1].area < f.area)
        // Same box as the ONNX reference (119.3, 104.2, 76.8, 101.5), score 0.94.
        near(119.3f, f.x, 1f)
        near(104.2f, f.y, 1f)
        near(76.8f, f.w, 1f)
        near(101.5f, f.h, 1f)
        near(0.94f, f.score, 0.02f)
        // Eyes above the nose, nose above the mouth, all inside the box.
        assertTrue(f.landmarks[1] < f.landmarks[5] && f.landmarks[5] < f.landmarks[7])
        for (i in 0 until 5) {
            assertTrue(f.landmarks[2 * i] in f.x..(f.x + f.w))
            assertTrue(f.landmarks[2 * i + 1] in f.y..(f.y + f.h))
        }
    }

    @Test
    fun letterboxRoundTrip() {
        val lb = Letterbox.of(640, 480, 320)
        assertEquals(0.5f, lb.scale)
        assertEquals(0f, lb.padX)
        assertEquals(40f, lb.padY)
        val face = com.geeui.voice.face.FaceBox(1f, 100f, 140f, 50f, 60f, FloatArray(10) { 150f })
        val back = face.unLetterbox(lb.scale, lb.padX, lb.padY)
        assertEquals(200f, back.x)
        assertEquals(200f, back.y)
        assertEquals(100f, back.w)
        assertEquals(220f, back.landmarks[1])
    }

    @Test
    fun alignmentRecoversARotatedScaledFace() {
        val t = FaceAlign.TEMPLATE_112
        val angle = 0.3
        val scale = 2.5f
        val src = FloatArray(10)
        for (i in 0 until 5) {
            val x = t[2 * i]
            val y = t[2 * i + 1]
            src[2 * i] = (scale * (cos(angle) * x - sin(angle) * y)).toFloat() + 200f
            src[2 * i + 1] = (scale * (sin(angle) * x + cos(angle) * y)).toFloat() + 80f
        }
        val m = FaceAlign.similarity(src)
        for (i in 0 until 5) {
            val (x, y) = FaceAlign.apply(m, src[2 * i], src[2 * i + 1])
            near(t[2 * i], x, 0.01f)
            near(t[2 * i + 1], y, 0.01f)
        }
    }

    @Test
    fun storeMatchesAboveThresholdOnly() {
        val store = FaceStore(threshold = 0.4f)
        val john = floatArrayOf(1f, 0f, 0f, 0f)
        val anna = floatArrayOf(0f, 1f, 0f, 0f)
        store.enroll("John", john)
        store.enroll("Anna", anna)
        assertEquals("John", store.match(floatArrayOf(0.9f, 0.1f, 0.05f, 0f)).name)
        assertEquals("Anna", store.match(floatArrayOf(0.1f, 0.9f, 0f, 0f)).name)
        val unknown = store.match(floatArrayOf(0f, 0f, 1f, 0f))
        assertNull(unknown.name)
        assertTrue(unknown.score < 0.4f)
        assertTrue(store.forget("Anna"))
        assertEquals(listOf("John"), store.names)
    }

    @Test
    fun storeKeepsTheLastSamplesAndSurvivesASaveLoad() {
        val store = FaceStore(maxPerPerson = 2)
        store.enroll("Jo\thn\n", floatArrayOf(1f, 2f, 3f))
        store.enroll("Jo hn", floatArrayOf(3f, 2f, 1f))
        store.enroll("Jo hn", floatArrayOf(0f, 0f, 5f))
        assertEquals(listOf("Jo hn"), store.names)
        assertEquals(2, store.count("Jo hn"))
        val copy = FaceStore()
        assertEquals(2, copy.load(store.serialize() + "broken line\n\tnoname\nX\tnot-base64!\n"))
        val m = copy.match(floatArrayOf(0f, 0f, 1f))
        assertEquals("Jo hn", m.name)
        near(1f, m.score, 1e-5f)
    }

    @Test
    fun thresholdSettingIsBounded() {
        assertEquals(FaceStore.DEFAULT_THRESHOLD, FaceStore.parseThreshold(""))
        assertEquals(0.45f, FaceStore.parseThreshold("0,45"))
        assertEquals(FaceStore.DEFAULT_THRESHOLD, FaceStore.parseThreshold("0.05"))
        assertEquals(FaceStore.DEFAULT_THRESHOLD, FaceStore.parseThreshold("abc"))
    }

    @Test
    fun cosineAndMean() {
        near(1f, FaceMath.cosine(floatArrayOf(1f, 1f), floatArrayOf(2f, 2f)), 1e-6f)
        near(0f, FaceMath.cosine(floatArrayOf(1f, 0f), floatArrayOf(0f, 3f)), 1e-6f)
        val m = FaceMath.mean(listOf(floatArrayOf(1f, 0f), floatArrayOf(0f, 1f)))
        near(0.7071f, m[0], 1e-3f)
    }

    @Test
    fun greeterOncePerCooldownAndOnlyWhileFresh() {
        val g = FaceGreeter(cooldownMs = 60_000, validMs = 10_000)
        g.onRecognized("John", 0)
        assertEquals("John", g.lastSeen)
        assertEquals("Bonjour John !", g.take(1_000, hour = 10))
        assertNull(g.take(1_500, hour = 10), "said once")
        g.onRecognized("John", 30_000)
        assertNull(g.take(31_000, hour = 10), "cooldown")
        g.onRecognized("John", 70_000)
        assertEquals("Bonsoir John !", g.take(71_000, hour = 21))
        g.onRecognized("Anna", 200_000)
        assertNull(g.take(215_000, hour = 10), "too old: Anna may have left")
        g.onRecognized("Paul", 300_000)
        g.onNobody()
        assertNull(g.take(300_100, hour = 10))
        assertEquals("", g.lastSeen)
    }

    private class Spoken : TextToSpeech {
        val lines = mutableListOf<String>()
        override fun speak(text: String, language: String) {
            lines += text
        }
        override fun stop() = Unit
    }

    @Test
    fun sessionGreetsBeforeAnsweringAndOnlyOnce() {
        val tts = Spoken()
        var pending: String? = "Bonjour John !"
        val session = VoiceSession(
            RecordingBus(),
            tts,
            FixedChat(),
            pause = {},
            greeting = { pending.also { pending = null } },
        )
        session.onUserText("quelle heure est-il")
        assertEquals("Bonjour John !", tts.lines.first())
        assertTrue(tts.lines.size >= 2, "the answer follows the greeting")
        val before = tts.lines.size
        session.onUserText("et demain")
        assertTrue(tts.lines.drop(before).none { it.contains("John") })
    }
}
