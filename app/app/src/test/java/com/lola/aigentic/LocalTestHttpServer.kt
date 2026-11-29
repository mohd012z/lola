package com.lola.aigentic

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicReference

/** Small loopback-only HTTP fixture using public JVM/Android APIs, not jdk.httpserver. */
internal class LocalTestHttpServer(
    private val maxRequests: Int = 2,
    private val responder: (path: String, port: Int) -> Reply
) : Closeable {
    data class Reply(
        val status: Int,
        val body: String = "",
        val headers: Map<String, String> = emptyMap()
    )

    private val listener = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    private val failure = AtomicReference<Throwable?>(null)
    val port: Int get() = listener.localPort

    private val worker = Thread({
        try {
            repeat(maxRequests) {
                listener.accept().use { socket ->
                    socket.soTimeout = 5000
                    val input = socket.getInputStream()
                    val headers = ByteArrayOutputStream()
                    var end = 0
                    while (headers.size() < 65536 && end != 4) {
                        val next = input.read()
                        if (next < 0) break
                        headers.write(next)
                        end = when {
                            end == 0 && next == 13 -> 1
                            end == 1 && next == 10 -> 2
                            end == 2 && next == 13 -> 3
                            end == 3 && next == 10 -> 4
                            next == 13 -> 1
                            else -> 0
                        }
                    }
                    val request = headers.toString(StandardCharsets.ISO_8859_1.name())
                    require(request.endsWith("\r\n\r\n")) { "Incomplete HTTP request headers" }
                    val path = request.lineSequence().first().split(' ').getOrNull(1) ?: ""
                    val length = Regex("(?im)^Content-Length:\\s*(\\d+)\\s*$")
                        .find(request)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                    var remaining = length
                    val buffer = ByteArray(4096)
                    while (remaining > 0) {
                        val read = input.read(buffer, 0, minOf(remaining, buffer.size))
                        require(read > 0) { "Incomplete HTTP request body" }
                        remaining -= read
                    }
                    val reply = responder(path, port)
                    val payload = reply.body.toByteArray(StandardCharsets.UTF_8)
                    val reason = when (reply.status) {
                        200 -> "OK"
                        302 -> "Found"
                        401 -> "Unauthorized"
                        else -> "Response"
                    }
                    val head = buildString {
                        append("HTTP/1.1 ${reply.status} $reason\r\n")
                        append("Content-Type: application/json; charset=utf-8\r\n")
                        append("Content-Length: ${payload.size}\r\n")
                        append("Connection: close\r\n")
                        for ((key, value) in reply.headers) {
                            require(!key.contains('\r') && !key.contains('\n'))
                            require(!value.contains('\r') && !value.contains('\n'))
                            append("$key: $value\r\n")
                        }
                        append("\r\n")
                    }
                    socket.getOutputStream().apply {
                        write(head.toByteArray(StandardCharsets.ISO_8859_1))
                        write(payload)
                        flush()
                    }
                }
            }
        } catch (e: SocketException) {
            if (!listener.isClosed) failure.set(e)
        } catch (e: SocketTimeoutException) {
            if (!listener.isClosed) failure.set(e)
        } catch (e: Throwable) {
            failure.set(e)
        }
    }, "lola-test-loopback-http").apply {
        isDaemon = true
        start()
    }

    override fun close() {
        listener.close()
        worker.join(2000)
        failure.get()?.let { throw AssertionError("Loopback HTTP fixture failed", it) }
    }
}
