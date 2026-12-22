package com.glider.agent

import android.net.Uri
import android.util.Base64
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Real-time Gemini 4 Live WebSocket client (v1beta BidiGenerateContent).
 * Streams 16kHz PCM mic audio + 1 FPS screen JPEG frames to Gemini,
 * receives 24kHz PCM voice replies + real Android OS action tool calls.
 */
class GeminiLiveClient(
    private val apiKey: String,
    private val voiceName: String = "Zephyr",
    private val listener: Listener,
) {
    interface Listener {
        fun onSocketOpen() {}
        fun onReady()
        fun onAudioChunk(pcm24k: ByteArray)
        fun onInterrupted()
        fun onToolCall(id: String, name: String, args: JSONObject)
        fun onError(message: String)
        fun onClosed()
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private var webSocket: WebSocket? = null
    @Volatile
    private var reportedError = false

    fun connect() {
        reportedError = false
        val encodedKey = Uri.encode(apiKey.trim())
        val url =
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=$encodedKey"

        val request = Request.Builder().url(url).build()
        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                listener.onSocketOpen()
                ws.send(buildSetupPayload().toString())
            }

            override fun onMessage(ws: WebSocket, text: String) {
                handleServerMessage(text)
            }

            // Gemini Live API BidiGenerateContent sends JSON server messages as binary frames.
            override fun onMessage(ws: WebSocket, bytes: ByteString) {
                handleServerMessage(bytes.utf8())
            }

            override fun onClosing(ws: WebSocket, code: Int, reason: String) {
                if (code != 1000 && !reportedError) {
                    reportedError = true
                    val detail = reason.ifBlank { "Connection closed (code $code)" }
                    listener.onError(detail)
                }
                ws.close(code, reason)
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                if (!reportedError) {
                    reportedError = true
                    val httpInfo = response?.let { "HTTP ${it.code}: ${it.message}" }
                    val msg = t.message?.takeIf { it.isNotBlank() } ?: httpInfo ?: "Gemini Live connection failed"
                    listener.onError(msg)
                }
                listener.onClosed()
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                if (code != 1000 && !reportedError) {
                    reportedError = true
                    val detail = reason.ifBlank { "Connection closed (code $code)" }
                    listener.onError(detail)
                }
                listener.onClosed()
            }
        })
    }

    private fun buildSetupPayload(): JSONObject {
        val toolDecls = JSONArray()
            .put(fnDecl("tap", "Tap screen at normalized 0-1000 coordinates.", listOf("x", "y", "label")))
            .put(fnDecl("swipe_drag", "Drag or swipe from (x1,y1) to (x2,y2) in 0-1000 coords.", listOf("x1", "y1", "x2", "y2", "label")))
            .put(fnDecl("type_text", "Type text into the focused Android input field.", listOf("text")))
            .put(fnDecl("open_app", "Open an installed Android app by name (e.g. camera, instagram, chrome, settings).", listOf("appName")))
            .put(fnDecl("press_home", "Go to the Android home screen.", emptyList()))
            .put(fnDecl("press_back", "Press the Android back button.", emptyList()))

        return JSONObject().put(
            "setup",
            JSONObject()
                .put("model", "models/gemini-4-live")
                .put(
                    "generationConfig",
                    JSONObject()
                        .put("responseModalities", JSONArray().put("AUDIO"))
                        .put(
                            "speechConfig",
                            JSONObject().put(
                                "voiceConfig",
                                JSONObject().put(
                                    "prebuiltVoiceConfig",
                                    JSONObject().put("voiceName", voiceName)
                                )
                            )
                        )
                )
                .put(
                    "systemInstruction",
                    JSONObject().put(
                        "parts",
                        JSONArray().put(
                            JSONObject().put(
                                "text",
                                "You are Glider, a fast background Android voice agent. You see the user's real Android screen in real time. " +
                                    "Speak briefly (2-6 words). Call tap, swipe_drag, type_text, open_app, press_home, or press_back immediately to carry out user commands using 0-1000 normalized screen coordinates."
                            )
                        )
                    )
                )
                .put("tools", JSONArray().put(JSONObject().put("functionDeclarations", toolDecls)))
        )
    }

    private fun fnDecl(name: String, description: String, props: List<String>): JSONObject {
        val properties = JSONObject()
        val required = JSONArray()
        for (p in props) {
            val type = if (p in setOf("x", "y", "x1", "y1", "x2", "y2")) "NUMBER" else "STRING"
            properties.put(p, JSONObject().put("type", type))
            required.put(p)
        }
        return JSONObject()
            .put("name", name)
            .put("description", description)
            .put(
                "parameters",
                JSONObject()
                    .put("type", "OBJECT")
                    .put("properties", properties)
                    .put("required", required)
            )
    }

    fun sendPcmAudio16k(pcmBytes: ByteArray) {
        val base64 = Base64.encodeToString(pcmBytes, Base64.NO_WRAP)
        val payload = JSONObject().put(
            "realtimeInput",
            JSONObject().put(
                "audio",
                JSONObject()
                    .put("mimeType", "audio/pcm;rate=16000")
                    .put("data", base64)
            )
        )
        webSocket?.send(payload.toString())
    }

    fun sendScreenFrameJpeg(jpegBytes: ByteArray) {
        val base64 = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)
        val payload = JSONObject().put(
            "realtimeInput",
            JSONObject().put(
                "video",
                JSONObject()
                    .put("mimeType", "image/jpeg")
                    .put("data", base64)
            )
        )
        webSocket?.send(payload.toString())
    }

    fun sendToolResponse(callId: String, name: String, resultJson: JSONObject) {
        val payload = JSONObject().put(
            "toolResponse",
            JSONObject().put(
                "functionResponses",
                JSONArray().put(
                    JSONObject()
                        .put("id", callId)
                        .put("name", name)
                        .put("response", resultJson)
                )
            )
        )
        webSocket?.send(payload.toString())
    }

    private fun handleServerMessage(raw: String) {
        val json = try {
            JSONObject(raw)
        } catch (_: Exception) {
            return
        }

        json.optJSONObject("error")?.let { err ->
            if (!reportedError) {
                reportedError = true
                listener.onError(err.optString("message", "Gemini Live error"))
            }
            return
        }

        if (json.has("setupComplete")) {
            listener.onReady()
            return
        }

        json.optJSONObject("serverContent")?.let { content ->
            if (content.optBoolean("interrupted", false)) {
                listener.onInterrupted()
            }
            val parts = content.optJSONObject("modelTurn")?.optJSONArray("parts")
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    val inline = parts.optJSONObject(i)?.optJSONObject("inlineData")
                    val b64 = inline?.optString("data")
                    if (!b64.isNullOrEmpty()) {
                        listener.onAudioChunk(Base64.decode(b64, Base64.DEFAULT))
                    }
                }
            }
        }

        json.optJSONObject("toolCall")?.optJSONArray("functionCalls")?.let { calls ->
            for (i in 0 until calls.length()) {
                val c = calls.optJSONObject(i) ?: continue
                listener.onToolCall(
                    id = c.optString("id"),
                    name = c.optString("name"),
                    args = c.optJSONObject("args") ?: JSONObject()
                )
            }
        }
    }

    fun close() {
        webSocket?.close(1000, "User stopped session")
        webSocket = null
    }
}
