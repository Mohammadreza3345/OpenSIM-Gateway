package com.opensim.gateway.gateway

import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Minimal HTTP/1.1 receiver built on a plain [ServerSocket].
 *
 * The gateway module is an Android library, so its unit tests compile against
 * `android.jar`, which has neither `com.sun.net.httpserver` nor `java.net.http`.
 * A raw socket server keeps the webhook tests exercising the real
 * `HttpURLConnection` client path without adding a test dependency.
 */
class RawHttpServer {

    data class Request(
        val method: String,
        val path: String,
        val headers: Map<String, String>,
        val body: String,
    )

    private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private var thread: Thread? = null

    val port: Int get() = server.localPort
    val requests = CopyOnWriteArrayList<Request>()

    /** Reply status sent for every request. */
    @Volatile
    var status: Int = 200

    fun start() {
        thread = Thread {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                runCatching { serve(socket) }
            }
        }.apply {
            isDaemon = true
            name = "raw-http-test"
            start()
        }
    }

    fun close() {
        runCatching { server.close() }
        thread?.interrupt()
    }

    private fun serve(socket: Socket) = socket.use { client ->
        client.soTimeout = 5_000
        val input = client.getInputStream()
        val head = readHead(input)
        if (head.isEmpty()) return@use
        val lines = head.trimEnd('\r', '\n').split("\r\n")
        val requestLine = lines.firstOrNull().orEmpty().split(' ')
        val headers = lines.drop(1)
            .filter { it.contains(':') }
            .associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
        val length = headers["content-length"]?.toIntOrNull() ?: 0
        val body = if (length > 0) String(readExactly(input, length), Charsets.UTF_8) else ""
        requests += Request(
            method = requestLine.getOrElse(0) { "" },
            path = requestLine.getOrElse(1) { "" },
            headers = headers,
            body = body,
        )
        val payload = "{}".toByteArray(Charsets.UTF_8)
        val response = buildString {
            append("HTTP/1.1 ").append(status).append(' ').append(reason(status)).append("\r\n")
            append("Content-Type: application/json\r\n")
            append("Content-Length: ").append(payload.size).append("\r\n")
            append("Connection: close\r\n\r\n")
        }.toByteArray(Charsets.UTF_8)
        client.getOutputStream().apply {
            write(response)
            write(payload)
            flush()
        }
    }

    private fun reason(code: Int): String = when (code) {
        200 -> "OK"
        202 -> "Accepted"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        500 -> "Internal Server Error"
        503 -> "Service Unavailable"
        else -> "Status"
    }

    companion object {
        fun readHead(input: InputStream): String {
            val buffer = StringBuilder()
            while (buffer.length < 65_536) {
                val byte = input.read()
                if (byte < 0) break
                buffer.append(byte.toChar())
                if (buffer.endsWith("\r\n\r\n")) break
            }
            return buffer.toString()
        }

        fun readExactly(input: InputStream, count: Int): ByteArray {
            val bytes = ByteArray(count)
            var read = 0
            while (read < count) {
                val n = input.read(bytes, read, count - read)
                if (n < 0) break
                read += n
            }
            return if (read == count) bytes else bytes.copyOf(read)
        }
    }
}

/**
 * Minimal RFC 6455 client: handshake validation plus text-frame decoding.
 *
 * Enough to prove that the gateway rejects unauthenticated upgrades, that an
 * authenticated upgrade yields the welcome frame, and that per-scope filtering
 * applies to broadcasts. It is deliberately not a general-purpose client.
 */
class WsClient(
    private val socket: Socket,
    private val input: InputStream,
    val handshakeStatus: Int,
) {

    /** Close code received from the server, when the socket was closed. */
    var closeCode: Int? = null
        private set

    /** @return the next text message, or null on timeout/close. */
    fun readText(timeoutMs: Int): String? {
        socket.soTimeout = timeoutMs
        return try {
            var result: String? = null
            while (result == null) {
                val first = input.read()
                if (first < 0) return null
                val opcode = first and 0x0F
                val second = input.read()
                if (second < 0) return null
                val masked = (second and 0x80) != 0
                var length = (second and 0x7F).toLong()
                if (length == 126L) {
                    length = ((input.read() shl 8) or input.read()).toLong()
                } else if (length == 127L) {
                    var value = 0L
                    repeat(8) { value = (value shl 8) or input.read().toLong() }
                    length = value
                }
                val mask = if (masked) readExactly(input, 4) else null
                if (length > 1_000_000) return null
                val payload = readExactly(input, length.toInt())
                if (mask != null) {
                    for (index in payload.indices) {
                        payload[index] = (payload[index].toInt() xor mask[index % 4].toInt()).toByte()
                    }
                }
                when (opcode) {
                    0x1 -> result = String(payload, Charsets.UTF_8)
                    0x8 -> {
                        if (payload.size >= 2) {
                            closeCode = ((payload[0].toInt() and 0xFF) shl 8) or (payload[1].toInt() and 0xFF)
                        }
                        return null
                    }
                    else -> Unit // ping/pong/continuation are not used by the gateway
                }
            }
            result
        } catch (_: java.net.SocketTimeoutException) {
            null
        } catch (_: java.io.IOException) {
            null
        }
    }

    fun close() {
        runCatching { socket.close() }
    }

    private fun readExactly(stream: InputStream, count: Int): ByteArray = RawHttpServer.readExactly(stream, count)

    companion object {
        private const val GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"

        fun connect(port: Int, path: String, timeoutMs: Int = 5_000): WsClient {
            val socket = Socket()
            socket.connect(InetSocketAddress("127.0.0.1", port), timeoutMs)
            socket.soTimeout = timeoutMs
            val key = Base64.getEncoder().encodeToString(
                ByteArray(16).also { java.security.SecureRandom().nextBytes(it) },
            )
            val request = buildString {
                append("GET ").append(path).append(" HTTP/1.1\r\n")
                append("Host: 127.0.0.1:").append(port).append("\r\n")
                append("Upgrade: websocket\r\n")
                append("Connection: Upgrade\r\n")
                append("Sec-WebSocket-Key: ").append(key).append("\r\n")
                append("Sec-WebSocket-Version: 13\r\n\r\n")
            }
            socket.getOutputStream().apply {
                write(request.toByteArray(Charsets.UTF_8))
                flush()
            }
            val head = RawHttpServer.readHead(socket.getInputStream())
            val status = head.substringBefore("\r\n").split(' ').getOrNull(1)?.toIntOrNull() ?: -1
            if (status == 101) {
                val accept = Regex("(?i)sec-websocket-accept:\\s*(\\S+)")
                    .find(head)?.groupValues?.get(1)
                val expected = Base64.getEncoder().encodeToString(
                    java.security.MessageDigest.getInstance("SHA-1")
                        .digest((key + GUID).toByteArray(Charsets.US_ASCII)),
                )
                check(accept == expected) { "Invalid Sec-WebSocket-Accept: $accept" }
            }
            return WsClient(socket, socket.getInputStream(), status)
        }
    }
}
