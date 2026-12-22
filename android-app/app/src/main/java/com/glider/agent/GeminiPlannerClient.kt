package com.glider.agent

import android.graphics.PointF
import android.net.Uri
import android.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Multi-step reasoning brain & AI complex-sketch planner powered by Gemini REST API.
 * Uses `gemini-helium` for fast multimodal thinking with automatic fallback to
 * `gemini-3.5-flash-lite`. All screenshots are read strictly from RAM (zero disk retention).
 */
class GeminiPlannerClient(private val apiKey: String) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val models = listOf("gemini-helium", "gemini-3.5-flash-lite")

    data class PlannedStep(
        val thought: String,
        val status: String,
        val done: Boolean,
        val action: String,
        val args: JSONObject,
    )

    /**
     * Given the user's high-level goal, latest screenshot JPEG, visible UI elements,
     * and actions already taken, returns the single best next step to move the task forward.
     */
    fun planNextAction(
        goal: String,
        screenJpeg: ByteArray?,
        uiElements: String,
        history: List<String>,
        customInstructions: String,
    ): PlannedStep? {
        val systemText = buildString {
            append(
                "You are Glider's autonomous Android planning brain. Your job is to COMPLETE the user's full multi-step goal " +
                    "without stopping halfway or asking the user to spoon-feed steps!\n" +
                    "Examples:\n" +
                    "- Goal: 'Play a funny video on YouTube' -> Do NOT stop after opening YouTube! " +
                    "Either call open_url('https://www.youtube.com/results?search_query=funny+video') OR open_app('youtube') -> click_text('Search') -> type_text('funny video', submit=true) -> tap the first real video thumbnail/title -> verify it is playing -> done=true!\n" +
                    "- Goal: 'Open WhatsApp and message Rahul hi' -> open_app('whatsapp') -> search/click Rahul -> type_text('hi') -> click Send -> done=true.\n" +
                    "- Always pick exact coordinates from the UI element list @(x,y) (0-1000 normalized) or visual screenshot.\n" +
                    "- If click_text failed in history, use tap(x,y) on the exact coordinate or scroll('down') to reveal it.\n" +
                    "- If a video/page is already playing or the goal is visibly achieved, return done=true.\n" +
                    "Available actions: open_app, open_url, click_text, tap, double_tap, long_press, type_text, clear_text, scroll, swipe_drag, press_back, press_home, open_recents, open_notifications, open_quick_settings, open_app_info, uninstall_app, draw_complex, draw_shape, wait, done.\n" +
                    "Respond with STRICT JSON ONLY:\n" +
                    "{\"thought\":\"short reasoning\",\"status\":\"2-4 word overlay label\",\"done\":false,\"action\":\"action_name\",\"args\":{...}}"
            )
            if (customInstructions.isNotBlank()) {
                append("\nUser instructions: ").append(customInstructions.trim())
            }
        }

        val promptText = buildString {
            append("GOAL: ").append(goal).append('\n')
            append("HISTORY (most recent last):\n")
            if (history.isEmpty()) {
                append("(none yet — pick the first step now)\n")
            } else {
                history.takeLast(8).forEachIndexed { idx, line ->
                    append(idx + 1).append(". ").append(line).append('\n')
                }
            }
            append("\nCURRENT SCREEN UI ELEMENTS (0-1000 coords):\n")
            append(uiElements.take(3600))
        }

        val parts = JSONArray().put(JSONObject().put("text", promptText))
        if (screenJpeg != null && screenJpeg.isNotEmpty()) {
            parts.put(
                JSONObject().put(
                    "inlineData",
                    JSONObject()
                        .put("mimeType", "image/jpeg")
                        .put("data", Base64.encodeToString(screenJpeg, Base64.NO_WRAP))
                )
            )
        }

        val raw = callGenerateContent(systemText, parts, temperature = 0.15) ?: return null
        val json = extractJsonObject(raw) ?: return null
        return PlannedStep(
            thought = json.optString("thought", ""),
            status = json.optString("status", "Working...").take(28),
            done = json.optBoolean("done", false) || json.optString("action") == "done",
            action = json.optString("action", "wait").lowercase().trim(),
            args = json.optJSONObject("args") ?: JSONObject(),
        )
    }

    /**
     * Generates clean multi-stroke vector polylines for ANY complex scene or object
     * (e.g. 'sports bike', 'robot', 'castle', 'elephant', 'India flag', 'garden with house and sun'),
     * mapped into the target pixel rectangle centered at (cx, cy) with radii (rx, ry).
     */
    fun generateComplexDrawingStrokes(
        description: String,
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float,
    ): List<List<PointF>> {
        val systemText =
            "You are a precision vector line-art artist. Convert the user's drawing request into clean, recognizable, " +
                "multi-stroke vector line drawings inside a normalized 0..1000 square canvas (center 500,500, leave ~80px margin).\n" +
                "Guidelines:\n" +
                "- Use 5 to 22 clean separate strokes (one stroke per contour/limb/wheel/detail so the pen lifts cleanly).\n" +
                "- For circles/curves (wheels, heads, eyes, petals, arches), emit 14-28 evenly spaced smooth points around the curve!\n" +
                "- For straight edges (walls, roofs, legs, flags), emit corner vertices.\n" +
                "- Keep total points reasonable (max ~220 total points across all strokes).\n" +
                "Respond with STRICT JSON ONLY:\n" +
                "{\"strokes\":[[{\"x\":500,\"y\":200},{\"x\":600,\"y\":400}], ...]}"

        val parts = JSONArray().put(
            JSONObject().put("text", "Draw: $description")
        )

        val raw = callGenerateContent(systemText, parts, temperature = 0.25) ?: return emptyList()
        val json = extractJsonObject(raw) ?: return emptyList()
        val strokesArr = json.optJSONArray("strokes") ?: return emptyList()

        val result = mutableListOf<List<PointF>>()
        for (i in 0 until minOf(strokesArr.length(), 28)) {
            val s = strokesArr.optJSONArray(i) ?: continue
            val pts = ArrayList<PointF>(s.length())
            for (j in 0 until s.length()) {
                val p = s.optJSONObject(j) ?: continue
                val nx = p.optDouble("x", Double.NaN)
                val ny = p.optDouble("y", Double.NaN)
                if (nx.isNaN() || ny.isNaN()) continue
                // Map 0..1000 normalized canvas into (cx-rx .. cx+rx, cy-ry .. cy+ry)
                val px = cx + (((nx.coerceIn(0.0, 1000.0) - 500.0) / 500.0) * rx).toFloat()
                val py = cy + (((ny.coerceIn(0.0, 1000.0) - 500.0) / 500.0) * ry).toFloat()
                pts.add(PointF(px, py))
            }
            if (pts.size >= 2) result.add(pts)
        }
        return result
    }

    private fun callGenerateContent(
        systemText: String,
        userParts: JSONArray,
        temperature: Double,
    ): String? {
        val bodyJson = JSONObject()
            .put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemText)))
            )
            .put(
                "contents",
                JSONArray().put(JSONObject().put("role", "user").put("parts", userParts))
            )
            .put(
                "generationConfig",
                JSONObject()
                    .put("temperature", temperature)
                    .put("responseMimeType", "application/json")
            )
            .toString()

        val encodedKey = Uri.encode(apiKey.trim())
        for (model in models) {
            try {
                val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$encodedKey"
                val req = Request.Builder()
                    .url(url)
                    .post(bodyJson.toRequestBody(jsonMedia))
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val rawResp = resp.body?.string().orEmpty()
                    val parsed = JSONObject(rawResp)
                    val text = parsed.optJSONArray("candidates")
                        ?.optJSONObject(0)
                        ?.optJSONObject("content")
                        ?.optJSONArray("parts")
                        ?.optJSONObject(0)
                        ?.optString("text")
                    if (!text.isNullOrBlank()) return text
                }
            } catch (_: Exception) {
                // Fall back to next model
            }
        }
        return null
    }

    private fun extractJsonObject(raw: String): JSONObject? {
        val cleaned = raw.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        return try {
            JSONObject(cleaned)
        } catch (_: Exception) {
            val start = cleaned.indexOf('{')
            val end = cleaned.lastIndexOf('}')
            if (start in 0 until end) {
                try { JSONObject(cleaned.substring(start, end + 1)) } catch (_: Exception) { null }
            } else null
        }
    }
}
