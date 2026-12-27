package com.geeui.voice

import com.geeui.voice.engine.LemonadeClient
import com.geeui.voice.engine.PcmAligner
import com.geeui.voice.engine.PcmStream
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PcmStreamTest {
    @Test
    fun prerollIs180ms() {
        assertEquals(8640, PcmStream.PREROLL_BYTES)
    }

    @Test
    fun onlyAnnouncedPcmIsStreamed() {
        val pcm = byteArrayOf(0x10, 0x00, 0x20, 0x00)
        assertTrue(PcmStream.acceptAsPcm("audio/L16; rate=24000; channels=1", pcm))
        assertTrue(PcmStream.acceptAsPcm("audio/pcm", pcm))
        // Kokoro : MP3, même si le type manque.
        assertFalse(PcmStream.acceptAsPcm("audio/mpeg", pcm))
        assertFalse(PcmStream.acceptAsPcm(null, pcm))
        assertFalse(PcmStream.acceptAsPcm("audio/wav", pcm))
        // Type PCM annoncé mais contenu WAV, MP3 ou erreur JSON.
        assertFalse(PcmStream.acceptAsPcm("audio/L16", "RIFF....WAVE".toByteArray()))
        assertFalse(PcmStream.acceptAsPcm("audio/L16", byteArrayOf(0xff.toByte(), 0xfb.toByte(), 0, 0)))
        assertFalse(PcmStream.acceptAsPcm("audio/L16", "ID3abc".toByteArray()))
        assertFalse(PcmStream.acceptAsPcm("audio/L16", "{\"error\":1}".toByteArray()))
        assertFalse(PcmStream.acceptAsPcm("audio/L16", ByteArray(0)))
    }

    @Test
    fun oddByteIsJoinedWithNextChunk() {
        val a = PcmAligner()
        val first = a.push(byteArrayOf(1, 2, 3))
        assertContentEquals(byteArrayOf(1, 2), first)
        assertTrue(a.hasCarry())
        val second = a.push(byteArrayOf(4, 5, 6, 7))
        assertContentEquals(byteArrayOf(3, 4, 5, 6), second)
        assertTrue(a.hasCarry())
        val third = a.push(byteArrayOf(8))
        assertContentEquals(byteArrayOf(7, 8), third)
        assertFalse(a.hasCarry())
    }

    @Test
    fun streamRequestAsksPcmAndReadsChunks() {
        val bodies = mutableListOf<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/models") { ex ->
            val out = "{\"data\":[{\"id\":\"kokoro-v1\"}]}".toByteArray()
            ex.sendResponseHeaders(200, out.size.toLong())
            ex.responseBody.use { it.write(out) }
        }
        server.createContext("/v1/audio/speech") { ex ->
            bodies += String(ex.requestBody.readBytes())
            ex.responseHeaders.add("Content-Type", "audio/L16")
            ex.sendResponseHeaders(200, 0) // morceaux
            ex.responseBody.use { out ->
                out.write(byteArrayOf(1, 2, 3))
                out.flush()
                out.write(byteArrayOf(4, 5))
            }
        }
        server.start()
        try {
            val client = LemonadeClient("http://127.0.0.1:${server.address.port}/v1", ttsModel = "kokoro-v1")
            val stream = client.openSpeechStream("bonjour", "ff_siwis", 1.1f)
            assertNotNull(stream)
            stream.use {
                assertTrue(it.ok)
                assertTrue(PcmStream.isPcmType(it.contentType))
                val all = it.readAll()
                assertContentEquals(byteArrayOf(1, 2, 3, 4, 5), all)
            }
            assertEquals(1, bodies.size)
            assertTrue(bodies[0].contains("\"response_format\":\"pcm\""), bodies[0])
            assertTrue(bodies[0].contains("\"voice\":\"ff_siwis\""), bodies[0])
            assertTrue(bodies[0].contains("\"speed\":1.100"), bodies[0])
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun streamRequestFailureIsReportedNotThrown() {
        val client = LemonadeClient("http://127.0.0.1:9/v1", ttsModel = "kokoro-v1")
        val stream = client.openSpeechStream("bonjour", "ff_siwis")
        if (stream != null) assertFalse(stream.ok)
    }
}
