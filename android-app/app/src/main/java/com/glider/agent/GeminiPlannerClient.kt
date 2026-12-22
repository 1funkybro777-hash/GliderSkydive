package com.glider.agent

import android.graphics.PointF
import android.net.Uri
import android.util.Log
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * AI vector line-art sketch planner for arbitrary complex drawings not covered
 * by [GliderShapeMath]'s built-in parametric templates.
 *
 * Multi-step phone control & reasoning now run NATIVELY inside `models/gemini-live-1`
 * with `thinkingConfig.thinkingLevel = "LOW"` and `NON_BLOCKING` tools — eliminating
 * extra REST hops and keeping voice, video, and actions tightly synchronized.
 */
class GeminiPlannerClient(private val apiKey: String) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(12, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    // Confirmed fast generateContent endpoints in Dec 2026
    private val models = listOf("gemini-3.5-flash-lite", "gemini-helium")

    /**
     * Generates clean multi-stroke vector polylines for ANY complex scene or object
     * (e.g. 'sports bike', 'robot', 'castle', 'elephant', 'India flag'), mapped into
     * the pixel rectangle centered at (cx, cy) with radii (rx, ry).
     */
    fun generateComplexDrawingStrokes(
        description: String,
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float,
    ): Pair<List<List<PointF>>, String?> {
        val systemText =
            "You are a precision vector line-art artist. Convert the drawing request into clean, recognizable, " +
                "multi-stroke vector line drawings inside a normalized 0..1000 square canvas (center 500,500, margin 80).\n" +
                "- Use 5 to 20 separate strokes (lift pen between parts/wheels/limbs/details).\n" +
                "- For circles/curves, emit 14-24 smooth evenly spaced points.\n" +
                "- Max ~200 total points across all strokes.\n" +
                "Return STRICT JSON ONLY:\n" +
                "{\"strokes\":[[{\"x\":500,\"y\":200},{\"x\":600,\"y\":400}], ...]}"

        val bodyJson = JSONObject()
            .put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemText)))
            )
            .put(
                "contents",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", JSONArray().put(JSONObject().put("text", "Draw: $description")))
                )
            )
            .put(
                "generationConfig",
                JSONObject()
                    .put("temperature", 0.25)
                    .put("responseMimeType", "application/json")
            )
            .toString()

        val encodedKey = Uri.encode(apiKey.trim())
        var lastError: String? = null

        for (model in models) {
            try {
                val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$encodedKey"
                val req = Request.Builder()
                    .url(url)
                    .post(bodyJson.toRequestBody(jsonMedia))
                    .build()
                client.newCall(req).execute().use { resp ->
                    val rawResp = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        lastError = "$model HTTP ${resp.code}: ${rawResp.take(160)}"
                        Log.e("GliderPlanner", lastError!!)
                        return@use
                    }
                    val parsed = JSONObject(rawResp)
                    val text = parsed.optJSONArray("candidates")
                        ?.optJSONObject(0)
                        ?.optJSONObject("content")
                        ?.optJSONArray("parts")
                        ?.optJSONObject(0)
                        ?.optString("text")
                    if (text.isNullOrBlank()) {
                        lastError = "$model returned empty text"
                        return@use
                    }
                    val strokes = parseStrokes(text, cx, cy, rx, ry)
                    if (strokes.isNotEmpty()) {
                        return strokes to null
                    }
                    lastError = "$model returned 0 valid strokes"
                }
            } catch (e: Exception) {
                lastError = "$model error: ${e.message ?: "failed"}"
                Log.e("GliderPlanner", lastError!!, e)
            }
        }
        return emptyList<List<PointF>>() to (lastError ?: "sketch_failed")
    }

    private fun parseStrokes(
        raw: String,
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float,
    ): List<List<PointF>> {
        val cleaned = raw.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val json = try {
            JSONObject(cleaned)
        } catch (_: Exception) {
            val start = cleaned.indexOf('{')
            val end = cleaned.lastIndexOf('}')
            if (start in 0 until end) {
                try { JSONObject(cleaned.substring(start, end + 1)) } catch (_: Exception) { return emptyList() }
            } else return emptyList()
        }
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
                val px = cx + (((nx.coerceIn(0.0, 1000.0) - 500.0) / 500.0) * rx).toFloat()
                val py = cy + (((ny.coerceIn(0.0, 1000.0) - 500.0) / 500.0) * ry).toFloat()
                pts.add(PointF(px, py))
            }
            if (pts.size >= 2) result.add(pts)
        }
        return result
    }
}
