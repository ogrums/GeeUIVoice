package com.geeui.voice

import com.geeui.voice.face.FaceBox
import com.geeui.voice.face.GazeTracker
import com.geeui.voice.session.InitiativePoller
import com.geeui.voice.session.MoodVector
import com.geeui.voiceemo.EmotionProsody
import com.geeui.voiceemo.Prosody
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Tests unitaires pour le suivi de regard fenêtré, le relais MOOD et le biais d'énergie prosodique. */
class GazeMoodRelayTest {

    private fun boxAt(eyeCenterX: Float, eyeCenterY: Float): FaceBox = FaceBox(
        score = 0.95f,
        x = eyeCenterX - 40f,
        y = eyeCenterY - 30f,
        w = 80f,
        h = 90f,
        landmarks = floatArrayOf(
            eyeCenterX - 15f, eyeCenterY,
            eyeCenterX + 15f, eyeCenterY,
            eyeCenterX, eyeCenterY + 18f,
            eyeCenterX - 14f, eyeCenterY + 36f,
            eyeCenterX + 14f, eyeCenterY + 36f,
        ),
    )

    @Test
    fun gazeNormalizesMirrorsDeadzoneAndRateLimits() {
        val tracker = GazeTracker(mirrorX = true, deadzone = 0.06f, alpha = 0.5f, minDelta = 0.04f, minPeriodMs = 250L)

        // Visage centré dans la zone morte -> (0, 0)
        val centered = tracker.rawTarget(boxAt(320f, 240f), 640, 480)
        assertEquals(0f, centered.gx)
        assertEquals(0f, centered.gy)

        // Visage à droite de l'image -> mirroir X négatif (robot regarde vers l'utilisateur)
        val right = tracker.update(boxAt(560f, 120f), 640, 480, nowMs = 1000L)
        assertNotNull(right)
        assertTrue(right.gx < -0.5f, "expected mirrored negative gx, got ${right.gx}")
        assertTrue(right.gy < -0.3f, "expected upward gy, got ${right.gy}")

        // Limite de cadence : 100 ms plus tard -> ignoré
        assertNull(tracker.update(boxAt(100f, 360f), 640, 480, nowMs = 1100L))

        // 300 ms plus tard -> lissé et émis
        val moved = tracker.update(boxAt(100f, 360f), 640, 480, nowMs = 1300L)
        assertNotNull(moved)
        assertTrue(moved.gx > right.gx, "expected gaze to move right")

        // Reset remet l'état à zéro pour la prochaine fenêtre de dialogue
        tracker.reset()
        val afterReset = tracker.update(boxAt(320f, 240f), 640, 480, nowMs = 2000L)
        assertNotNull(afterReset)
        assertEquals(0f, afterReset.gx)
    }

    @Test
    fun pollerParsesMoodVectorAndPreservesLabelCompatibility() {
        val raw = """{"items": [], "mood": {"label": "content", "energy": 0.74, "valence": 0.81, "curiosity": 0.52}}"""
        val mv = InitiativePoller.parseMoodVector(raw)
        assertNotNull(mv)
        assertEquals("content", mv.label)
        assertEquals(0.74f, mv.energy, 1e-3f)
        assertEquals(0.81f, mv.valence, 1e-3f)
        assertEquals(0.52f, mv.curiosity, 1e-3f)

        val labels = mutableListOf<String>()
        val vectors = mutableListOf<MoodVector>()
        val poller = InitiativePoller(
            fetch = { raw },
            ack = { _, _ -> },
            idle = { true },
            say = {},
            onMood = { labels += it },
            onMoodVector = { vectors += it },
        )
        poller.poll()
        assertEquals(listOf("content"), labels)
        assertEquals(1, vectors.size)

        // Rétro-compatibilité : un ancien sidecar qui n'envoie que "label" ne casse rien
        assertNull(InitiativePoller.parseMoodVector("""{"items": [], "mood": {"label": "calme"}}"""))
    }

    @Test
    fun prosodyEnergyBiasIsNeutralAtBaselineAndGentleAtExtremes() {
        val base = Prosody(speed = 1.0f, pitch = 1.0f, gain = 1.0f)
        assertEquals(base, EmotionProsody.withEnergyBias(base, 0.65f))

        val high = EmotionProsody.withEnergyBias(base, 0.95f)
        assertTrue(high.speed > 1.0f && high.speed <= 1.06f)
        assertTrue(high.pitch > 1.0f && high.pitch <= 1.05f)

        val low = EmotionProsody.withEnergyBias(base, 0.25f)
        assertTrue(low.speed < 1.0f && low.speed >= 0.94f)
        assertTrue(low.pitch < 1.0f && low.pitch >= 0.95f)
    }

    @Test
    fun defaultGazeRateLimitKeepsNpuLoadGentle() {
        val tracker = GazeTracker()
        assertNotNull(tracker.update(boxAt(500f, 200f), 640, 480, nowMs = 1000L))
        // 300 ms later: still rate-limited under the 500 ms default floor
        assertNull(tracker.update(boxAt(150f, 200f), 640, 480, nowMs = 1300L))
        // 600 ms later: emitted smoothly
        assertNotNull(tracker.update(boxAt(150f, 200f), 640, 480, nowMs = 1600L))
    }
}
