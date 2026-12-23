package com.glider.agent

import android.graphics.PointF
import android.net.Uri
import android.util.Base64
import android.util.Log
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Lightweight, low-latency REST helper for Android:
 * 1. [locateTarget]: fast single-pass bounding-box vision grounder (thinkingBudget=0)
 *    used ONLY when an icon/button has no Accessibility text label (e.g. YouTube gear icon).
 * 2. [generateComplexDrawingStrokes]: AI vector line-art generator for custom drawings
 *    not covered by [GliderShapeMath]'s built-in parametric templates.
 */
class GeminiPlannerClient(private val apiKey: String) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(14, TimeUnit.SECONDS)
        .writeTimeout(8, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    data class GroundHit(val px: Float, val py: Float, val label: String)

    /**
     * Finds the exact pixel center (px, py) of a described unlabeled button/icon inside
     * [jpegBytes] using a single fast REST vision pass with ModelManager fallback.
     */
    fun locateTarget(
        jpegBytes: ByteArray,
        screenW: Int,
        screenH: Int,
        description: String,
    ): Pair<GroundHit?, String?> {
        val desc = description.trim()
        if (desc.isEmpty()) return null to "empty_description"
        if (jpegBytes.isEmpty()) return null to "no_screen_frame"

        val b64 = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)
        val prompt =
            "Locate the EXACT clickable UI element matching: \"$desc\".\n" +
                "Return STRICT JSON ONLY:\n" +
                "{\"found\":true,\"label\":\"short name\",\"box_2d\":[ymin,xmin,ymax,xmax]}\n" +
                "with normalized 0..1000 coordinates tightly around ONLY that button/icon/row.\n" +
                "If not visible, return {\"found\":false,\"label\":\"\",\"box_2d\":[]}."

        val encodedKey = Uri.encode(apiKey.trim())
        val candidates = ModelManager.pickCandidates(ModelManager.Track.REST)
            .ifEmpty { ModelManager.DEFAULT_REST_FALLBACKS }
        var lastError: String? = null
        var lastReason = ""
        var triedPrev = ""

        for (model in candidates) {
            val genCfg = JSONObject()
                .put("temperature", 0.0)
                .put("responseMimeType", "application/json")
            ModelManager.restThinkingConfig(model)?.let { genCfg.put("thinkingConfig", it) }

            val bodyJson = JSONObject()
                .put(
                    "contents",
                    JSONArray().put(
                        JSONObject()
                            .put("role", "user")
                            .put(
                                "parts",
                                JSONArray()
                                    .put(JSONObject().put("text", prompt))
                                    .put(
                                        JSONObject().put(
                                            "inlineData",
                                            JSONObject()
                                                .put("mimeType", "image/jpeg")
                                                .put("data", b64)
                                        )
                                    )
                            )
                    )
                )
                .put("generationConfig", genCfg)
                .toString()

            try {
                val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$encodedKey"
                val req = Request.Builder()
                    .url(url)
                    .post(bodyJson.toRequestBody(jsonMedia))
                    .build()
                client.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        val info = ModelManager.markError(ModelManager.Track.REST, model, resp.code, raw.take(200))
                        lastError = "$model HTTP ${resp.code}"
                        lastReason = "${ModelManager.displayName(model)} ${info.reason}"
                        Log.w("GliderGrounder", "$lastError: ${raw.take(120)}")
                        if (info.kind == "fatal") return null to lastError
                        triedPrev = model
                        return@use
                    }
                    val text = JSONObject(raw).optJSONArray("candidates")
                        ?.optJSONObject(0)?.optJSONObject("content")
                        ?.optJSONArray("parts")?.optJSONObject(0)?.optString("text").orEmpty()
                    val cleaned = text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
                    val obj = JSONObject(cleaned)
                    if (triedPrev.isNotEmpty()) {
                        ModelManager.markActive(ModelManager.Track.REST, model, lastReason.ifEmpty { "Fallback active" })
                    } else {
                        ModelManager.markActive(ModelManager.Track.REST, model)
                    }
                    if (!obj.optBoolean("found", false)) {
                        return null to "target_not_found:$desc"
                    }
                    val box = obj.optJSONArray("box_2d") ?: return@use
                    if (box.length() != 4) return@use
                    val y1 = box.optDouble(0).coerceIn(0.0, 1000.0)
                    val x1 = box.optDouble(1).coerceIn(0.0, 1000.0)
                    val y2 = box.optDouble(2).coerceIn(0.0, 1000.0)
                    val x2 = box.optDouble(3).coerceIn(0.0, 1000.0)
                    if (x2 <= x1 || y2 <= y1) return@use
                    val px = (((x1 + x2) * 0.5) / 1000.0 * screenW).toFloat()
                    val py = (((y1 + y2) * 0.5) / 1000.0 * screenH).toFloat()
                    val label = obj.optString("label", desc).take(32)
                    return GroundHit(px, py, label) to null
                }
            } catch (e: Exception) {
                val info = ModelManager.markError(ModelManager.Track.REST, model, null, e.message.orEmpty())
                lastError = "$model error: ${e.message ?: "failed"}"
                lastReason = "${ModelManager.displayName(model)} ${info.reason}"
                if (info.kind == "fatal") return null to lastError
                triedPrev = model
            }
        }
        return null to (lastError ?: "grounding_failed")
    }

    /**
     * Fast single-pass visual action verification (thinkingBudget=0).
     * Checks whether [jpegBytes] visibly matches [expectation] (e.g. "YouTube quality is 1080p",
     * "cat drawing visible on canvas", "text 'hello' was typed").
     * Returns Triple(verified, observedSummary, errorOrNull).
     */
    fun verifyScreen(
        jpegBytes: ByteArray,
        expectation: String,
    ): Triple<Boolean, String, String?> {
        val exp = expectation.trim()
        if (exp.isEmpty()) return Triple(false, "empty_expectation", "empty_expectation")
        if (jpegBytes.isEmpty()) return Triple(false, "no_screen_frame", "no_screen_frame")

        val b64 = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)
        val prompt =
            "Look closely at this screenshot and verify whether the expected result ACTUALLY happened:\n" +
                "Expected: \"$exp\"\n" +
                "Be strictly honest — only set verified=true if there is clear visual evidence on screen.\n" +
                "Return STRICT JSON ONLY:\n" +
                "{\"verified\":true,\"observed\":\"short factual description of what is actually shown\"}"

        val encodedKey = Uri.encode(apiKey.trim())
        val candidates = ModelManager.pickCandidates(ModelManager.Track.REST)
            .ifEmpty { ModelManager.DEFAULT_REST_FALLBACKS }
        var lastError: String? = null
        var lastReason = ""
        var triedPrev = ""

        for (model in candidates) {
            val genCfg = JSONObject()
                .put("temperature", 0.0)
                .put("responseMimeType", "application/json")
            ModelManager.restThinkingConfig(model)?.let { genCfg.put("thinkingConfig", it) }

            val bodyJson = JSONObject()
                .put(
                    "contents",
                    JSONArray().put(
                        JSONObject()
                            .put("role", "user")
                            .put(
                                "parts",
                                JSONArray()
                                    .put(JSONObject().put("text", prompt))
                                    .put(
                                        JSONObject().put(
                                            "inlineData",
                                            JSONObject()
                                                .put("mimeType", "image/jpeg")
                                                .put("data", b64)
                                        )
                                    )
                            )
                    )
                )
                .put("generationConfig", genCfg)
                .toString()

            try {
                val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$encodedKey"
                val req = Request.Builder()
                    .url(url)
                    .post(bodyJson.toRequestBody(jsonMedia))
                    .build()
                client.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        val info = ModelManager.markError(ModelManager.Track.REST, model, resp.code, raw.take(200))
                        lastError = "$model HTTP ${resp.code}"
                        lastReason = "${ModelManager.displayName(model)} ${info.reason}"
                        Log.w("GliderVerify", "$lastError: ${raw.take(120)}")
                        if (info.kind == "fatal") return Triple(false, "verification_unavailable ($lastError)", lastError)
                        triedPrev = model
                        return@use
                    }
                    val text = JSONObject(raw).optJSONArray("candidates")
                        ?.optJSONObject(0)?.optJSONObject("content")
                        ?.optJSONArray("parts")?.optJSONObject(0)?.optString("text").orEmpty()
                    val cleaned = text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
                    val obj = JSONObject(cleaned)
                    if (triedPrev.isNotEmpty()) {
                        ModelManager.markActive(ModelManager.Track.REST, model, lastReason.ifEmpty { "Fallback active" })
                    } else {
                        ModelManager.markActive(ModelManager.Track.REST, model)
                    }
                    val verified = obj.optBoolean("verified", false)
                    val observed = obj.optString("observed", "")
                        .trim()
                        .ifEmpty { if (verified) "verified" else "expected state not visible" }
                        .take(160)
                    return Triple(verified, observed, null)
                }
            } catch (e: Exception) {
                val info = ModelManager.markError(ModelManager.Track.REST, model, null, e.message.orEmpty())
                lastError = "$model error: ${e.message ?: "failed"}"
                lastReason = "${ModelManager.displayName(model)} ${info.reason}"
                if (info.kind == "fatal") return Triple(false, "verification_unavailable ($lastError)", lastError)
                triedPrev = model
            }
        }
        return Triple(false, "verification_unavailable (${lastError ?: "failed"})", lastError ?: "verification_failed")
    }

    /**
     * Generates clean multi-stroke vector polylines for ANY complex scene or object
     * mapped into the pixel rectangle centered at (cx, cy) with radii (rx, ry).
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
                "- Use 5 to 18 separate strokes (lift pen between parts/wheels/limbs/details).\n" +
                "- For circles/curves, emit 14-22 smooth evenly spaced points.\n" +
                "- Max ~180 total points across all strokes.\n" +
                "Return STRICT JSON ONLY:\n" +
                "{\"strokes\":[[{\"x\":500,\"y\":200},{\"x\":600,\"y\":400}]]}"

        val encodedKey = Uri.encode(apiKey.trim())
        val candidates = ModelManager.pickCandidates(ModelManager.Track.REST)
            .ifEmpty { ModelManager.DEFAULT_REST_FALLBACKS }
        var lastError: String? = null
        var lastReason = ""
        var triedPrev = ""

        for (model in candidates) {
            val genCfg = JSONObject()
                .put("temperature", 0.2)
                .put("responseMimeType", "application/json")
            ModelManager.restThinkingConfig(model)?.let { genCfg.put("thinkingConfig", it) }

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
                .put("generationConfig", genCfg)
                .toString()

            try {
                val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$encodedKey"
                val req = Request.Builder()
                    .url(url)
                    .post(bodyJson.toRequestBody(jsonMedia))
                    .build()
                client.newCall(req).execute().use { resp ->
                    val rawResp = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        val info = ModelManager.markError(ModelManager.Track.REST, model, resp.code, rawResp.take(200))
                        lastError = "$model HTTP ${resp.code}: ${rawResp.take(140)}"
                        lastReason = "${ModelManager.displayName(model)} ${info.reason}"
                        Log.e("GliderPlanner", lastError!!)
                        if (info.kind == "fatal") return emptyList<List<PointF>>() to lastError
                        triedPrev = model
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
                        triedPrev = model
                        return@use
                    }
                    val strokes = parseStrokes(text, cx, cy, rx, ry)
                    if (strokes.isNotEmpty()) {
                        if (triedPrev.isNotEmpty()) {
                            ModelManager.markActive(ModelManager.Track.REST, model, lastReason.ifEmpty { "Fallback active" })
                        } else {
                            ModelManager.markActive(ModelManager.Track.REST, model)
                        }
                        return GliderDrawingPlugin.smoothStrokes(strokes, samplesPerSeg = 3) to null
                    }
                    lastError = "$model returned 0 valid strokes"
                    triedPrev = model
                }
            } catch (e: Exception) {
                val info = ModelManager.markError(ModelManager.Track.REST, model, null, e.message.orEmpty())
                lastError = "$model error: ${e.message ?: "failed"}"
                lastReason = "${ModelManager.displayName(model)} ${info.reason}"
                Log.e("GliderPlanner", lastError!!, e)
                if (info.kind == "fatal") return emptyList<List<PointF>>() to lastError
                triedPrev = model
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
