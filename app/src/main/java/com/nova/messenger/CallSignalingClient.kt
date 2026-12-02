package com.nova.messenger

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Authenticated NOVA call-event transport.
 *
 * The server relays signaling only; this class deliberately does not pretend
 * to create a media connection. WebRTC PeerConnection must consume offer,
 * answer and ICE events in the call UI.
 */
class CallSignalingClient(
    baseHttpUrl: String,
    token: String,
    private val onEvent: (JSONObject) -> Unit,
    private val onState: (String) -> Unit
) {
    private val client = OkHttpClient.Builder()
        .pingInterval(25, TimeUnit.SECONDS)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private val socketUrl = baseHttpUrl.trimEnd('/')
        .replaceFirst("https://", "wss://")
        .replaceFirst("http://", "ws://") + "/api/events"

    private val socket: WebSocket = client.newWebSocket(
        Request.Builder()
            .url(socketUrl)
            .header("Authorization", "Bearer $token")
            .build(),
        object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                onState("connected")
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                try { onEvent(JSONObject(text)) } catch (_: Exception) { }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                onState("closing")
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                onState("closed")
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                onState("error: ${t.message ?: "connection failed"}")
            }
        }
    )

    fun send(type: String, recipient: String, data: JSONObject = JSONObject(), groupId: Long? = null): Boolean {
        val supported = setOf(
            "call.invite", "call.accept", "call.reject", "call.end",
            "call.offer", "call.answer", "call.ice", "call.reaction"
        )
        if (type !in supported) return false
        if (groupId == null && recipient.isBlank()) return false
        val event = JSONObject()
            .put("type", type)
            .put("to", recipient)
            .put("data", data)
        if (groupId != null && groupId > 0L) event.put("groupId", groupId)
        return socket.send(event.toString())
    }

    fun close() {
        socket.close(1000, "Call screen closed")
        client.dispatcher.executorService.shutdown()
    }
}
