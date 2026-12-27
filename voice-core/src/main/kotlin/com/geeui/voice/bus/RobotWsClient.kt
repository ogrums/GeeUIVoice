/** Lightweight RFC 6455 WebSocket client connecting GeeUIVoice to the sidecar's /robot channel. */
package com.geeui.voice.bus

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean

/** Connects to ws://<sidecar>/robot, relays commands to RobotBus, and replies with ack frames. */
class RobotWsClient(
    private val sidecarUrl: String,
    private val bus: RobotBus,
    private val token: String = "",
    private val log: (String) -> Unit = {},
    private val onSpeak: (String, String) -> Unit = { _, _ -> },
    private val reconnectDelayMs: Long = 3_000L,
) {
    private val running = AtomicBoolean(false)
    private val rng = SecureRandom()
    private val writeLock = Any()
    @Volatile private var worker: Thread? = null
    @Volatile private var activeSocket: Socket? = null
    @Volatile private var activeOut: OutputStream? = null

    /** Start the background WebSocket client loop (safe to call once). */
    fun start() {
        if (!running.compareAndSet(false, true)) return
        val t = Thread({ runLoop() }, "robot-ws-client")
        t.isDaemon = true
        worker = t
        t.start()
    }

    /** Stop the client and close any open socket cleanly. */
    fun stop() {
        running.set(false)
        try { activeSocket?.close() } catch (_: Exception) {}
        activeSocket = null
        activeOut = null
        worker?.interrupt()
        worker = null
    }

    /** Send a text JSON frame (masked per RFC 6455) if currently connected. */
    fun sendText(json: String): Boolean {
        val out = activeOut ?: return false
        return try {
            synchronized(writeLock) {
                writeClientFrame(out, 0x1, json.toByteArray(Charsets.UTF_8))
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Reconnect loop that keeps the channel alive while the service runs. */
    private fun runLoop() {
        while (running.get()) {
            try {
                connectOnce()
            } catch (e: Exception) {
                if (running.get()) log("robot-ws erreur : " + e.message)
            } finally {
                try { activeSocket?.close() } catch (_: Exception) {}
                activeSocket = null
                activeOut = null
            }
            if (!running.get()) break
            try { Thread.sleep(reconnectDelayMs) } catch (_: InterruptedException) { break }
        }
    }

    /** Open one RFC 6455 WebSocket session and read server frames until closed. */
    private fun connectOnce() {
        val target = resolveEndpoint(sidecarUrl)
        val socket = Socket()
        socket.connect(InetSocketAddress(target.host, target.port), 5_000)
        socket.soTimeout = 0
        activeSocket = socket

        val input = BufferedInputStream(socket.getInputStream())
        val output = BufferedOutputStream(socket.getOutputStream())
        activeOut = output

        val keyBytes = ByteArray(16).also { rng.nextBytes(it) }
        val wsKey = Base64.getEncoder().encodeToString(keyBytes)
        val req = buildString {
            append("GET ").append(target.path).append(" HTTP/1.1\r\n")
            append("Host: ").append(target.host).append(":").append(target.port).append("\r\n")
            append("Upgrade: websocket\r\n")
            append("Connection: Upgrade\r\n")
            append("Sec-WebSocket-Key: ").append(wsKey).append("\r\n")
            append("Sec-WebSocket-Version: 13\r\n")
            if (token.isNotBlank()) append("X-Robot-Token: ").append(token.trim()).append("\r\n")
            append("\r\n")
        }
        synchronized(writeLock) {
            output.write(req.toByteArray(Charsets.US_ASCII))
            output.flush()
        }

        val statusLine = readHeaderBlock(input)
        if (!statusLine.contains("101")) {
            throw IllegalStateException("handshake refusé: $statusLine")
        }
        log("robot-ws connecté " + target.host + ":" + target.port + target.path)
        sendText(RobotChannel.statusJson())

        while (running.get()) {
            val (opcode, payload) = readServerFrame(input) ?: break
            when (opcode) {
                0x8 -> {
                    synchronized(writeLock) { writeClientFrame(output, 0x8, payload.copyOf(minOf(payload.size, 125))) }
                    break
                }
                0x9 -> {
                    synchronized(writeLock) { writeClientFrame(output, 0xA, payload.copyOf(minOf(payload.size, 125))) }
                }
                0x1 -> handleTextMessage(String(payload, Charsets.UTF_8))
                else -> {}
            }
        }
    }

    /** Parse one server JSON message, execute it on the bus, and send back an ack. */
    private fun handleTextMessage(raw: String) {
        when (val frame = RobotChannel.parseServerFrame(raw)) {
            is RobotFrame.Command -> {
                val order = frame.order
                if (order.needsConfirm) {
                    sendText(RobotChannel.ackJson(order.id, false, "confirmation requise"))
                    return
                }
                val ok = RobotChannel.execute(order, bus)
                sendText(RobotChannel.ackJson(order.id, ok, if (ok) null else "action refusée"))
            }
            is RobotFrame.Speak -> onSpeak(frame.text, frame.emotion)
            is RobotFrame.Unknown -> {}
        }
    }

    /** Read the HTTP 101 response header block and return its first status line. */
    private fun readHeaderBlock(input: InputStream): String {
        val buf = ByteArrayOutputStream()
        var matched = 0
        val sep = byteArrayOf(13, 10, 13, 10)
        while (buf.size() < 8192) {
            val b = input.read()
            if (b < 0) throw IllegalStateException("connexion fermée pendant le handshake")
            buf.write(b)
            matched = if (b.toByte() == sep[matched]) matched + 1 else if (b == 13) 1 else 0
            if (matched == 4) break
        }
        val text = buf.toString(Charsets.US_ASCII.name())
        return text.lineSequence().firstOrNull().orEmpty()
    }

    /** Read one unmasked RFC 6455 server frame, or null on clean EOF. */
    private fun readServerFrame(input: InputStream): Pair<Int, ByteArray>? {
        val b0 = input.read()
        if (b0 < 0) return null
        val b1 = input.read()
        if (b1 < 0) return null
        val opcode = b0 and 0x0F
        val masked = (b1 and 0x80) != 0
        var len = (b1 and 0x7F).toLong()
        if (len == 126L) {
            val h = readExact(input, 2)
            len = (((h[0].toInt() and 0xFF) shl 8) or (h[1].toInt() and 0xFF)).toLong()
        } else if (len == 127L) {
            val h = readExact(input, 8)
            len = 0L
            for (byte in h) len = (len shl 8) or (byte.toInt() and 0xFF).toLong()
        }
        if (len < 0 || len > 65536) throw IllegalStateException("frame trop grande")
        val mask = if (masked) readExact(input, 4) else null
        val data = if (len > 0) readExact(input, len.toInt()) else ByteArray(0)
        if (mask != null) {
            for (i in data.indices) data[i] = (data[i].toInt() xor mask[i % 4].toInt()).toByte()
        }
        return opcode to data
    }

    /** Write one masked RFC 6455 client frame. */
    private fun writeClientFrame(out: OutputStream, opcode: Int, payload: ByteArray) {
        val mask = ByteArray(4).also { rng.nextBytes(it) }
        out.write(0x80 or (opcode and 0x0F))
        when {
            payload.size < 126 -> out.write(0x80 or payload.size)
            payload.size < 65536 -> {
                out.write(0x80 or 126)
                out.write((payload.size shr 8) and 0xFF)
                out.write(payload.size and 0xFF)
            }
            else -> throw IllegalArgumentException("payload trop grand")
        }
        out.write(mask)
        val masked = ByteArray(payload.size)
        for (i in payload.indices) masked[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
        out.write(masked)
        out.flush()
    }

    /** Read exactly count bytes from input or throw if the stream ends early. */
    private fun readExact(input: InputStream, count: Int): ByteArray {
        val out = ByteArray(count)
        var off = 0
        while (off < count) {
            val n = input.read(out, off, count - off)
            if (n < 0) throw IllegalStateException("socket fermée")
            off += n
        }
        return out
    }

    internal data class Endpoint(val host: String, val port: Int, val path: String)

    companion object {
        private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"

        /** Compute the RFC 6455 Sec-WebSocket-Accept header value (useful for tests). */
        fun acceptKey(key: String): String {
            val sha1 = MessageDigest.getInstance("SHA-1")
                .digest((key.trim() + WS_GUID).toByteArray(Charsets.US_ASCII))
            return Base64.getEncoder().encodeToString(sha1)
        }

        /** Convert a sidecar base URL (http://host:13306 or ws://host:13306/robot) into host/port/path. */
        internal fun resolveEndpoint(url: String): Endpoint {
            val trimmed = url.trim().ifEmpty { "http://127.0.0.1:13306" }
            val normalized = if ("://" in trimmed) trimmed else "ws://$trimmed"
            val uri = URI(normalized)
            val host = uri.host ?: "127.0.0.1"
            val port = if (uri.port > 0) uri.port else 13306
            val path = uri.rawPath?.takeIf { it.isNotBlank() && it != "/" } ?: "/robot"
            return Endpoint(host, port, path)
        }
    }
}
