package com.msa.lola.telegram

import com.msa.lola.engine.Cancellation
import com.msa.lola.engine.GenerateRequest
import com.msa.lola.engine.LocalEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

/** Explicitly enabled foreground-only bridge. No tools, filesystem access or cloud fallback. */
class RemoteGgufBridge(private val engine: LocalEngine, private val scope: CoroutineScope) {
    private val client = OkHttpClient.Builder().followRedirects(false)
        .followSslRedirects(false).pingInterval(30, TimeUnit.SECONDS).build()
    private val mutableStatus = MutableStateFlow("Disconnected")
    val status = mutableStatus.asStateFlow()
    private var socket: WebSocket? = null
    private var active: Cancellation? = null
    private val seen = LinkedHashSet<String>()

    @Synchronized
    fun start(endpoint: String, token: String) {
        val url = BridgeProtocol.validateEndpoint(endpoint)
        require(token.length in 32..256 && token.all { it.isLetterOrDigit() || it in "-_" }) {
            "Enter the gateway device secret (32–256 URL-safe characters)"
        }
        stop()
        mutableStatus.value = "Connecting"
        socket = client.newWebSocket(Request.Builder().url(url)
            .header("Authorization", "Bearer " + token).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                synchronized(this@RemoteGgufBridge) {
                    if (socket === webSocket) mutableStatus.value = "Connected — local GGUF only"
                }
            }
            override fun onMessage(webSocket: WebSocket, text: String) = receive(webSocket, text)
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
                disconnected(webSocket, "Disconnected — check gateway and token")
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) =
                disconnected(webSocket, "Disconnected")
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                disconnected(webSocket, "Disconnected")
            }
        })
    }

    @Synchronized
    fun stop() {
        active?.cancel()
        socket?.cancel()
        socket = null
        mutableStatus.value = "Disconnected"
    }

    @Synchronized
    private fun disconnected(ws: WebSocket, message: String) {
        if (socket !== ws) return
        active?.cancel()
        socket = null
        mutableStatus.value = message
    }

    @Synchronized
    private fun receive(ws: WebSocket, text: String) {
        if (socket !== ws) return
        val job = try { BridgeProtocol.parse(text) } catch (_: Exception) {
            ws.close(1008, "Invalid protocol")
            disconnected(ws, "Disconnected — invalid job")
            return
        }
        if (job.id in seen) return
        if (active != null) {
            ws.send(BridgeProtocol.result(job.id, "busy", "Local engine is busy"))
            return
        }
        seen.add(job.id)
        if (seen.size > 256) seen.remove(seen.first())
        val cancellation = Cancellation()
        active = cancellation
        mutableStatus.value = "Generating locally"
        scope.launch(Dispatchers.IO) {
            try {
                val result = if (!engine.health().ready) {
                    BridgeProtocol.result(job.id, "unavailable", "Load a GGUF model in LOLA first")
                } else {
                    val generated = engine.generate(GenerateRequest(prompt = job.prompt), cancellation)
                    check(generated.local && generated.provider == "local-gguf")
                    BridgeProtocol.result(job.id, "ok", generated.text)
                }
                synchronized(this@RemoteGgufBridge) {
                    if (socket === ws && !cancellation.cancelled) ws.send(result)
                }
            } catch (_: Exception) {
                synchronized(this@RemoteGgufBridge) {
                    if (socket === ws && !cancellation.cancelled)
                        ws.send(BridgeProtocol.result(job.id, "error", "Local inference failed"))
                }
            } finally {
                synchronized(this@RemoteGgufBridge) {
                    if (active === cancellation) active = null
                    if (socket === ws) mutableStatus.value = "Connected — local GGUF only"
                }
            }
        }
    }
}
