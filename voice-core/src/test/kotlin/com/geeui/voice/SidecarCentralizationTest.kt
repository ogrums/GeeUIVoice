package com.geeui.voice

import com.geeui.voice.engine.EmotionStt
import com.geeui.voice.engine.LemonadeClient
import com.geeui.voice.engine.SidecarEndpoint
import com.geeui.voice.engine.SpeechToText
import com.geeui.voiceemo.Emotion
import com.geeui.voiceemo.HostConfig
import com.geeui.voiceemo.TtsEngine
import com.geeui.voiceemo.TtsRoute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SidecarCentralizationTest {
    @Test
    fun sidecarEndpointNormalizesBaseAndV1() {
        assertEquals(HostConfig.SIDECAR, SidecarEndpoint.baseUrl(null))
        assertEquals(HostConfig.SIDECAR, SidecarEndpoint.baseUrl("   "))
        assertEquals("http://nimbus:13306", SidecarEndpoint.baseUrl("http://nimbus:13306/"))
        assertEquals("http://nimbus:13306", SidecarEndpoint.baseUrl("http://nimbus:13306/v1/"))
        assertEquals("http://nimbus:13306", SidecarEndpoint.baseUrl("http://nimbus:13306/api/v1"))
        assertEquals("http://nimbus:13306/v1", SidecarEndpoint.v1("http://nimbus:13306/"))
    }

    @Test
    fun parseHealthDoesNotEnableCosyWhenDisabledOrMissing() {
        val disabled = SidecarEndpoint.parseHealth(
            200,
            """{"status":"ok","service":"geeuivoice-sidecar","cosyvoice_enabled":false}""",
        )
        assertTrue(disabled.ok)
        assertFalse(disabled.cosyVoiceEnabled)

        val missing = SidecarEndpoint.parseHealth(200, """{"status":"ok"}""")
        assertTrue(missing.ok)
        assertFalse(missing.cosyVoiceEnabled)

        val error = SidecarEndpoint.parseHealth(404, """{"error":"not found"}""")
        assertFalse(error.ok)
        assertFalse(error.cosyVoiceEnabled)
    }

    @Test
    fun parseHealthEnablesCosyOnlyWhenExplicitlyTrue() {
        val enabled = SidecarEndpoint.parseHealth(
            200,
            """{"status":"ok","cosyvoice_enabled": true}""",
        )
        assertTrue(enabled.ok)
        assertTrue(enabled.cosyVoiceEnabled)

        // Avec cosyOk=0 (cosyvoice_enabled=false), TtsRoute ne choisit pas CosyVoice même pour une phrase joyeuse.
        assertEquals(TtsEngine.KOKORO, TtsRoute.choose("Super !", Emotion.HAPPY, sidecarOkAt = 0L, now = 1_000L))
        // Avec cosyOk=1_000 (cosyvoice_enabled=true), TtsRoute choisit CosyVoice.
        assertEquals(TtsEngine.COSYVOICE, TtsRoute.choose("Super !", Emotion.HAPPY, sidecarOkAt = 1_000L, now = 1_000L))
    }

    @Test
    fun emotionSttWithoutFallbackDoesNotCallLemonadeOnError() {
        val unreachable = LemonadeClient("http://127.0.0.1:1/v1")
        var okSeen: Boolean? = null
        val stt = EmotionStt(unreachable, fallback = null) { okSeen = it }
        val text = stt.transcribe(ByteArray(320), 16_000)
        assertEquals("", text)
        assertEquals(false, okSeen)
    }

    @Test
    fun emotionSttKeepsOptionalFallbackCompatibility() {
        val unreachable = LemonadeClient("http://127.0.0.1:1/v1")
        var fallbackCalled = false
        val fakeFallback = object : SpeechToText {
            override fun transcribe(pcm16le: ByteArray, sampleRate: Int): String {
                fallbackCalled = true
                return "secours"
            }
        }
        val stt = EmotionStt(unreachable, fallback = fakeFallback)
        assertEquals("secours", stt.transcribe(ByteArray(320), 16_000))
        assertTrue(fallbackCalled)
    }
}
