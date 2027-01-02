/** Unit tests for RobotChannel (protocol P2) and live RFC 6455 RobotWsClient roundtrip. */
package com.geeui.voice

import com.geeui.voice.bus.RobotBus
import com.geeui.voice.bus.RobotChannel
import com.geeui.voice.bus.RobotFrame
import com.geeui.voice.bus.RobotWsClient
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RobotWsClientTest {

    private class FakeBus : RobotBus {
        val faces = mutableListOf<String>()
        val params = mutableListOf<String>()
        val latch = CountDownLatch(1)
        override fun showFace(faceId: String) { faces += faceId }
        override fun showFaceParams(paramsJson: String) { params += paramsJson; latch.countDown() }
        override fun speechCmd(command: String, data: String) {}
        override fun speakText(text: String) {}
        override fun controlMotion(number: Int, step: Int, speed: Int) {}
        override fun antennaLight(on: Boolean, color: Int) {}
        override fun ears(cmd: Int, step: Int, speed: Int, angle: Int) {}
    }

    @Test
    fun expressionCommandSupportsCodeAndParamsWithHoldMs() {
        val bus = FakeBus()
        val raw = """{"type":"command","id":"c1","action":"expression","code":"h0020","params":{"eyeR":0.0,"blush":0.8},"hold_ms":900}"""
        val frame = RobotChannel.parseServerFrame(raw) as RobotFrame.Command
        assertTrue(RobotChannel.execute(frame.order, bus))
        assertEquals(listOf("h0020"), bus.faces)
        assertEquals(1, bus.params.size)
        assertTrue(bus.params[0].contains("\"eyeR\":0.0"))
        assertTrue(bus.params[0].contains("\"blush\":0.8"))
        assertTrue(bus.params[0].contains("\"hold_ms\":900"))
    }

    @Test
    fun expressionCommandSupportsParamsOnlyAndRejectsOutOfBounds() {
        val bus = FakeBus()
        val okFrame = RobotChannel.parseServerFrame(
            """{"type":"command","id":"c2","action":"expression","params":{"action":"wink_left"}}""",
        ) as RobotFrame.Command
        assertTrue(RobotChannel.execute(okFrame.order, bus))
        assertTrue(bus.faces.isEmpty())
        assertEquals(listOf("""{"action":"wink_left"}"""), bus.params)

        val badFrame = RobotChannel.parseServerFrame(
            """{"type":"command","id":"c3","action":"expression","params":{"eyeL":2.5}}""",
        ) as RobotFrame.Command
        assertFalse(RobotChannel.execute(badFrame.order, bus))
    }

    @Test
    fun liveWebSocketClientReceivesExpressionParamsAndRepliesWithAck() {
        val bus = FakeBus()
        val ackLatch = CountDownLatch(1)
        var receivedAck: String? = null

        val server = ServerSocket(0)
        val port = server.localPort
        val serverThread = Thread {
            server.use { ss ->
                val sock = ss.accept()
                sock.use { s ->
                    val input = BufferedInputStream(s.getInputStream())
                    val output = BufferedOutputStream(s.getOutputStream())
                    val sb = StringBuilder()
                    while (true) {
                        val b = input.read()
                        if (b < 0) break
                        sb.append(b.toChar())
                        if (sb.endsWith("\r\n\r\n")) break
                    }
                    val lines = sb.toString().split("\r\n")
                    val keyLine = lines.first { it.startsWith("Sec-WebSocket-Key:", ignoreCase = true) }
                    val key = keyLine.substringAfter(":").trim()
                    val accept = RobotWsClient.acceptKey(key)
                    val resp = "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n"
                    output.write(resp.toByteArray(Charsets.US_ASCII))
                    output.flush()

                    val cmd = """{"type":"command","id":"c9","action":"expression","code":"h0027","params":{"blush":0.85},"hold_ms":700}""".toByteArray(Charsets.UTF_8)
                    output.write(0x81)
                    output.write(cmd.size)
                    output.write(cmd)
                    output.flush()

                    repeat(4) {
                        val f0 = input.read()
                        if (f0 < 0) return@repeat
                        val f1 = input.read()
                        val len = f1 and 0x7F
                        val mask = ByteArray(4) { input.read().toByte() }
                        val data = ByteArray(len) { i -> (input.read() xor (mask[i % 4].toInt() and 0xFF)).toByte() }
                        val text = String(data, Charsets.UTF_8)
                        if (text.contains("\"type\":\"ack\"")) {
                            receivedAck = text
                            ackLatch.countDown()
                            return@repeat
                        }
                    }
                }
            }
        }
        serverThread.isDaemon = true
        serverThread.start()

        val client = RobotWsClient("http://127.0.0.1:$port", bus, reconnectDelayMs = 200)
        client.start()
        try {
            assertTrue(bus.latch.await(3, TimeUnit.SECONDS), "expected showFaceParams to be called")
            assertTrue(ackLatch.await(3, TimeUnit.SECONDS), "expected ack frame from client")
            assertEquals(listOf("h0027"), bus.faces)
            assertTrue(bus.params[0].contains("\"blush\":0.85"))
            assertNotNull(receivedAck)
            assertTrue(receivedAck!!.contains("\"id\":\"c9\""))
            assertTrue(receivedAck!!.contains("\"ok\":true"))
        } finally {
            client.stop()
            serverThread.join(1000)
        }
    }
}
