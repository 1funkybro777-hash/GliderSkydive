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
        val pointItemSchema = JSONObject()
            .put("type", "OBJECT")
            .put(
                "properties",
                JSONObject()
                    .put("x", prop("NUMBER", "Normalized X coordinate (0-1000)."))
                    .put("y", prop("NUMBER", "Normalized Y coordinate (0-1000)."))
            )
            .put("required", JSONArray().put("x").put("y"))

        val toolDecls = JSONArray()
            // Touch & gestures
            .put(
                fnDeclTyped(
                    "tap",
                    "Tap screen at normalized 0-1000 coordinates.",
                    mapOf(
                        "x" to prop("NUMBER", "X coordinate 0-1000."),
                        "y" to prop("NUMBER", "Y coordinate 0-1000."),
                        "label" to prop("STRING", "Short action label.")
                    ),
                    listOf("x", "y")
                )
            )
            .put(
                fnDeclTyped(
                    "double_tap",
                    "Double-tap at normalized 0-1000 coordinates (e.g. like a post or zoom).",
                    mapOf(
                        "x" to prop("NUMBER", "X coordinate 0-1000."),
                        "y" to prop("NUMBER", "Y coordinate 0-1000."),
                        "label" to prop("STRING", "Short label.")
                    ),
                    listOf("x", "y")
                )
            )
            .put(
                fnDeclTyped(
                    "long_press",
                    "Long-press at normalized 0-1000 coordinates (context menu, drag icons, select).",
                    mapOf(
                        "x" to prop("NUMBER", "X coordinate 0-1000."),
                        "y" to prop("NUMBER", "Y coordinate 0-1000."),
                        "durationMs" to prop("NUMBER", "Hold duration in ms (400-3000, default 700)."),
                        "label" to prop("STRING", "Short label.")
                    ),
                    listOf("x", "y")
                )
            )
            .put(
                fnDeclTyped(
                    "swipe_drag",
                    "Swipe or drag from (x1,y1) to (x2,y2) in 0-1000 coordinates.",
                    mapOf(
                        "x1" to prop("NUMBER", "Start X 0-1000."),
                        "y1" to prop("NUMBER", "Start Y 0-1000."),
                        "x2" to prop("NUMBER", "End X 0-1000."),
                        "y2" to prop("NUMBER", "End Y 0-1000."),
                        "durationMs" to prop("NUMBER", "Duration in ms (default 520)."),
                        "label" to prop("STRING", "Short label.")
                    ),
                    listOf("x1", "y1", "x2", "y2")
                )
            )
            .put(
                fnDeclTyped(
                    "scroll",
                    "Scroll the screen in a direction: down, up, left, or right.",
                    mapOf("direction" to prop("STRING", "One of: down, up, left, right.")),
                    listOf("direction")
                )
            )
            .put(
                fnDeclTyped(
                    "draw_touch_path",
                    "Draw a real finger stroke inside drawing/paint/story apps along 0-1000 coordinate points.",
                    mapOf(
                        "points" to JSONObject()
                            .put("type", "ARRAY")
                            .put("description", "Ordered list of points (0-1000 coords) to draw through.")
                            .put("items", pointItemSchema),
                        "durationMs" to prop("NUMBER", "Stroke duration in ms (default 900)."),
                        "label" to prop("STRING", "Short description.")
                    ),
                    listOf("points")
                )
            )
            // Text & clipboard
            .put(
                fnDeclTyped(
                    "type_text",
                    "Type text into the focused (or first visible) editable Android text field.",
                    mapOf(
                        "text" to prop("STRING", "Text to enter."),
                        "submit" to prop("BOOLEAN", "If true, press IME Enter/Search/Send after typing.")
                    ),
                    listOf("text")
                )
            )
            .put(fnDeclTyped("clear_text", "Clear text in the focused editable field.", emptyMap(), emptyList()))
            .put(
                fnDeclTyped(
                    "set_clipboard",
                    "Copy text to the Android clipboard.",
                    mapOf("text" to prop("STRING", "Text to copy.")),
                    listOf("text")
                )
            )
            // Smart UI tree & click-by-label
            .put(
                fnDeclTyped(
                    "get_screen_elements",
                    "Inspect the active screen's accessibility UI tree and return visible buttons, inputs, labels, and exact 0-1000 coordinates. Use this for accurate multi-step tasks.",
                    emptyMap(),
                    emptyList()
                )
            )
            .put(
                fnDeclTyped(
                    "click_text",
                    "Click a visible button or UI element directly by its text or content description.",
                    mapOf("query" to prop("STRING", "Visible label or description to click.")),
                    listOf("query")
                )
            )
            // Overlay drawing (draws over ANY app without blocking touch)
            .put(
                fnDeclTyped(
                    "draw_shape",
                    "Draw a visual highlight/annotation over ANY Android app without blocking touches. Supported shapes: circle, rect, arrow, text, path.",
                    mapOf(
                        "shape" to prop("STRING", "One of: circle, rect, arrow, text, path."),
                        "x" to prop("NUMBER", "Center/start X (0-1000). Used for circle, text."),
                        "y" to prop("NUMBER", "Center/start Y (0-1000). Used for circle, text."),
                        "radius" to prop("NUMBER", "Circle radius in 0-1000 units (default 65)."),
                        "x1" to prop("NUMBER", "Left/start X (0-1000). Used for rect, arrow."),
                        "y1" to prop("NUMBER", "Top/start Y (0-1000). Used for rect, arrow."),
                        "x2" to prop("NUMBER", "Right/end X (0-1000). Used for rect, arrow."),
                        "y2" to prop("NUMBER", "Bottom/end Y (0-1000). Used for rect, arrow."),
                        "points" to JSONObject()
                            .put("type", "ARRAY")
                            .put("description", "List of {x,y} points (0-1000) for shape='path'.")
                            .put("items", pointItemSchema),
                        "color" to prop("STRING", "Color name (red, blue, green, yellow, orange, purple, cyan, white) or #RRGGBB."),
                        "strokeWidth" to prop("NUMBER", "Line width in px (default 10)."),
                        "label" to prop("STRING", "Optional text badge or callout text.")
                    ),
                    listOf("shape")
                )
            )
            .put(fnDeclTyped("clear_drawings", "Clear all drawn overlay shapes and annotations from the screen.", emptyMap(), emptyList()))
            // System navigation
            .put(fnDeclTyped("press_home", "Go to the Android home screen.", emptyMap(), emptyList()))
            .put(fnDeclTyped("press_back", "Press the Android back button.", emptyMap(), emptyList()))
            .put(fnDeclTyped("open_recents", "Open the recent apps switcher.", emptyMap(), emptyList()))
            .put(fnDeclTyped("open_notifications", "Pull down the Android notification shade.", emptyMap(), emptyList()))
            .put(fnDeclTyped("open_quick_settings", "Open Android Quick Settings panel.", emptyMap(), emptyList()))
            // App & web control
            .put(
                fnDeclTyped(
                    "open_app",
                    "Launch an installed Android app by name or package (e.g. youtube, camera, instagram, whatsapp, chrome, settings, play store).",
                    mapOf("appName" to prop("STRING", "Friendly app name or package name.")),
                    listOf("appName")
                )
            )
            .put(fnDeclTyped("list_apps", "List installed launcher apps and their package names.", emptyMap(), emptyList()))
            .put(
                fnDeclTyped(
                    "open_url",
                    "Open a website URL or deep link directly in Chrome or its matching app.",
                    mapOf("url" to prop("STRING", "URL to open, e.g. https://youtube.com.")),
                    listOf("url")
                )
            )
            .put(
                fnDeclTyped(
                    "open_app_info",
                    "Open Android App Info settings for an app (clear cache, storage, permissions, force stop).",
                    mapOf("appName" to prop("STRING", "Friendly app name or package name.")),
                    listOf("appName")
                )
            )
            .put(
                fnDeclTyped(
                    "uninstall_app",
                    "Open the official Android uninstall confirmation dialog for an app. Ask the user for verbal confirmation before tapping the final Uninstall/OK button.",
                    mapOf("appName" to prop("STRING", "App name or package name to uninstall.")),
                    listOf("appName")
                )
            )
            .put(
                fnDeclTyped(
                    "wait",
                    "Pause briefly so an app, dialog, or upload can finish loading before the next action.",
                    mapOf("ms" to prop("NUMBER", "Wait time in milliseconds (200-5000).")),
                    listOf("ms")
                )
            )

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
                                "You are Glider, a powerful Skydive-style background Android AI agent with full screen vision and OS control. " +
                                    "Reply naturally in the user's language (Hindi or English) and keep spoken replies concise (2-8 words while acting). " +
                                    "You can perform multi-step tasks autonomously: open apps (YouTube, Camera, Instagram, WhatsApp, Settings, etc.), " +
                                    "upload videos step by step, search, scroll, fill forms, copy/paste, navigate, open URLs, inspect App Info, " +
                                    "draw highlights/arrows/shapes/freehand paths over any app using draw_shape, " +
                                    "draw with real touch strokes inside drawing apps using draw_touch_path, " +
                                    "and launch the Android uninstall dialog using uninstall_app. " +
                                    "BEST PRACTICE: After opening an app or moving to a new screen, call wait (700-1500ms) and get_screen_elements " +
                                    "to read exact button labels and 0-1000 coordinates, then use click_text or tap with high accuracy. Keep chaining tools until the task is complete. " +
                                    "SAFETY: Before tapping the final confirmation button for irreversible actions—uninstalling/deleting an app, sending a message/email, " +
                                    "publishing/uploading a video publicly, or completing a payment—briefly ask the user to confirm and wait for their yes."
                            )
                        )
                    )
                )
                .put("tools", JSONArray().put(JSONObject().put("functionDeclarations", toolDecls)))
        )
    }

    private fun prop(type: String, description: String): JSONObject =
        JSONObject().put("type", type).put("description", description)

    private fun fnDeclTyped(
        name: String,
        description: String,
        props: Map<String, JSONObject>,
        requiredList: List<String>,
    ): JSONObject {
        val properties = JSONObject()
        for ((k, v) in props) {
            properties.put(k, v)
        }
        val required = JSONArray()
        for (r in requiredList) {
            required.put(r)
        }
        val params = JSONObject()
            .put("type", "OBJECT")
            .put("properties", properties)
        if (requiredList.isNotEmpty()) {
            params.put("required", required)
        }
        return JSONObject()
            .put("name", name)
            .put("description", description)
            .put("parameters", params)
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
