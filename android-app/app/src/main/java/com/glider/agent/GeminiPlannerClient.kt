package com.glider.agent

import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Low-latency REST vision, grounding & sketching helper for Android:
 * 1. [locateTarget]: native-res bounding-box grounder + zero-retraining Iterative Narrowing
 *    crop-and-zoom for small/crowded icons (PDF §2.3 & §4 exact offset mapping).
 * 2. [verifyScreen] & [critiqueDrawing]: single-pass outcome verification & post-draw critique.
 * 3. [captureDiffPercent]: fast pixel-percentage diff (`open-mobile-mcp` capture_diff pattern).
 * 4. [generateComplexDrawingStrokes]: AI vector line-art generator with ModelManager fallback.
 */
class GeminiPlannerClient(private val apiKey: String) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .writeTimeout(8, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    data class GroundHit(val px: Float, val py: Float, val label: String)
    data class DrawCritique(val looksGood: Boolean, val score: Int, val critique: String, val fixHint: String)

    companion object {
        /** Maps coordinates predicted on a scaled/letterboxed image back into original device pixels. */
        fun toDeviceCoords(
            predX: Double,
            predY: Double,
            scale: Double,
            padLeft: Double = 0.0,
            padTop: Double = 0.0,
            maxW: Int? = null,
            maxH: Int? = null,
        ): Pair<Int, Int> {
            val safeScale = scale.coerceAtLeast(1e-6)
            var dx = ((predX - padLeft) / safeScale).roundToInt()
            var dy = ((predY - padTop) / safeScale).roundToInt()
            if (maxW != null && maxH != null) {
                dx = dx.coerceIn(0, (maxW - 1).coerceAtLeast(0))
                dy = dy.coerceIn(0, (maxH - 1).coerceAtLeast(0))
            }
            return dx to dy
        }

        /** Fast `capture_diff` percentage between two JPEG frames (0.0 .. 100.0). */
        fun captureDiffPercent(beforeJpeg: ByteArray, afterJpeg: ByteArray): Double {
            if (beforeJpeg.isEmpty() || afterJpeg.isEmpty()) return 0.0
            var bmpA: Bitmap? = null
            var bmpB: Bitmap? = null
            return try {
                val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                bmpA = BitmapFactory.decodeByteArray(beforeJpeg, 0, beforeJpeg.size, opts)
                bmpB = BitmapFactory.decodeByteArray(afterJpeg, 0, afterJpeg.size, opts)
                if (bmpA == null || bmpB == null) return 0.0
                val gw = 32
                val gh = 48
                var changed = 0
                val total = gw * gh
                for (gy in 0 until gh) {
                    val ay = ((gy + 0.5f) * bmpA.height / gh).toInt().coerceIn(0, bmpA.height - 1)
                    val by = ((gy + 0.5f) * bmpB.height / gh).toInt().coerceIn(0, bmpB.height - 1)
                    for (gx in 0 until gw) {
                        val ax = ((gx + 0.5f) * bmpA.width / gw).toInt().coerceIn(0, bmpA.width - 1)
                        val bx = ((gx + 0.5f) * bmpB.width / gw).toInt().coerceIn(0, bmpB.width - 1)
                        val ca = bmpA.getPixel(ax, ay)
                        val cb = bmpB.getPixel(bx, by)
                        val la = (((ca shr 16) and 0xFF) * 3 + ((ca shr 8) and 0xFF) * 6 + (ca and 0xFF)) / 10
                        val lb = (((cb shr 16) and 0xFF) * 3 + ((cb shr 8) and 0xFF) * 6 + (cb and 0xFF)) / 10
                        if (abs(la - lb) >= 12) changed++
                    }
                }
                Math.round(changed * 1000.0 / total) / 10.0
            } catch (_: Throwable) {
                0.0
            } finally {
                bmpA?.recycle()
                bmpB?.recycle()
            }
        }
    }

    private fun callJson(jpegBytes: ByteArray, prompt: String, temp: Double = 0.0): Pair<JSONObject?, String?> {
        val b64 = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)
        val encodedKey = Uri.encode(apiKey.trim())
        val candidates = ModelManager.pickCandidates(ModelManager.Track.REST)
            .ifEmpty { ModelManager.DEFAULT_REST_FALLBACKS }
        var lastError: String? = null
        var lastReason = ""
        var triedPrev = ""

        for (model in candidates) {
            val genCfg = JSONObject()
                .put("temperature", temp)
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
                val req = Request.Builder().url(url).post(bodyJson.toRequestBody(jsonMedia)).build()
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
                    return obj to null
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
     * Finds the exact pixel center (px, py) of a described unlabeled button/icon inside
     * [jpegBytes], running progressive Iterative Narrowing crop-and-zoom for small icons.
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

        val prompt =
            "Locate the EXACT clickable UI element matching: \"$desc\".\n" +
                "Original device size: ${screenW}x${screenH}.\n" +
                "Return STRICT JSON ONLY:\n" +
                "{\"found\":true,\"label\":\"short name\",\"box_2d\":[ymin,xmin,ymax,xmax]}\n" +
                "with normalized 0..1000 coordinates tightly around ONLY that button/icon/row.\n" +
                "If not visible, return {\"found\":false,\"label\":\"\",\"box_2d\":[]}."

        val (obj, err) = callJson(jpegBytes, prompt, 0.0)
        if (obj == null) return null to err
        if (!obj.optBoolean("found", false)) return null to "target_not_found:$desc"
        val box = obj.optJSONArray("box_2d") ?: return null to "invalid_box"
        if (box.length() != 4) return null to "invalid_box"
        val y1 = box.optDouble(0).coerceIn(0.0, 1000.0)
        val x1 = box.optDouble(1).coerceIn(0.0, 1000.0)
        val y2 = box.optDouble(2).coerceIn(0.0, 1000.0)
        val x2 = box.optDouble(3).coerceIn(0.0, 1000.0)
        if (x2 <= x1 || y2 <= y1) return null to "invalid_box"

        var label = obj.optString("label", desc).take(32)
        val bw = ((x2 - x1) / 1000.0) * screenW
        val bh = ((y2 - y1) / 1000.0) * screenH
        var cx = (((x1 + x2) * 0.5) / 1000.0) * screenW
        var cy = (((y1 + y2) * 0.5) / 1000.0) * screenH

        // Iterative Narrowing: 1 zoom round for small toolbar icons (<110x90 px),
        // 2 progressive rounds for tiny icons (<56x48 px).
        val extraRounds = when {
            bw < 56.0 || bh < 48.0 -> 2
            bw < 110.0 || bh < 90.0 -> 1
            else -> 0
        }
        if (extraRounds > 0) {
            var fullBmp: Bitmap? = null
            try {
                fullBmp = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size)
                if (fullBmp != null && fullBmp.width >= 120 && fullBmp.height >= 120) {
                    val imgW = fullBmp.width
                    val imgH = fullBmp.height
                    val sx = imgW.toDouble() / screenW.coerceAtLeast(1)
                    val sy = imgH.toDouble() / screenH.coerceAtLeast(1)
                    var gxImg = cx * sx
                    var gyImg = cy * sy
                    var winW = (bw * sx * 5.0).coerceAtLeast(180.0)
                    var winH = (bh * sy * 5.0).coerceAtLeast(180.0)

                    var round = 0
                    while (round < extraRounds) {
                        val cw = winW.roundToInt().coerceIn(64, imgW)
                        val ch = winH.roundToInt().coerceIn(64, imgH)
                        val ox = (gxImg - cw * 0.5).roundToInt().coerceIn(0, (imgW - cw).coerceAtLeast(0))
                        val oy = (gyImg - ch * 0.5).roundToInt().coerceIn(0, (imgH - ch).coerceAtLeast(0))
                        val crop = Bitmap.createBitmap(fullBmp, ox, oy, cw, ch)
                        val upscale = if (cw < 640) minOf(2.2, 640.0 / cw) else 1.0
                        val sendBmp = if (upscale > 1.05) {
                            Bitmap.createScaledBitmap(crop, (cw * upscale).roundToInt(), (ch * upscale).roundToInt(), true)
                        } else crop
                        val out = ByteArrayOutputStream()
                        sendBmp.compress(Bitmap.CompressFormat.JPEG, 88, out)
                        if (sendBmp !== crop) sendBmp.recycle()
                        crop.recycle()

                        val zPrompt =
                            "Zoom refinement pass ${round + 2} around: \"$desc\".\n" +
                                "Return the EXACT tight bounding box inside THIS crop (0..1000 normalized).\n" +
                                "STRICT JSON ONLY: {\"found\":true,\"label\":\"short\",\"box_2d\":[ymin,xmin,ymax,xmax]}."
                        val (zObj, _) = callJson(out.toByteArray(), zPrompt, 0.0)
                        val zBox = zObj?.takeIf { it.optBoolean("found", false) }?.optJSONArray("box_2d")
                        if (zBox == null || zBox.length() != 4) break
                        val ry1 = zBox.optDouble(0).coerceIn(0.0, 1000.0)
                        val rx1 = zBox.optDouble(1).coerceIn(0.0, 1000.0)
                        val ry2 = zBox.optDouble(2).coerceIn(0.0, 1000.0)
                        val rx2 = zBox.optDouble(3).coerceIn(0.0, 1000.0)
                        if (rx2 <= rx1 || ry2 <= ry1) break
                        val predX = ((rx1 + rx2) * 0.5 / 1000.0) * cw * upscale
                        val predY = ((ry1 + ry2) * 0.5 / 1000.0) * ch * upscale
                        val (lx, ly) = toDeviceCoords(predX, predY, upscale, 0.0, 0.0, cw, ch)
                        gxImg = (ox + lx).toDouble()
                        gyImg = (oy + ly).toDouble()
                        label = zObj.optString("label", label).take(32)
                        winW = (cw * 0.55).coerceAtLeast(96.0)
                        winH = (ch * 0.55).coerceAtLeast(96.0)
                        round++
                    }
                    cx = (gxImg / sx).coerceIn(0.0, (screenW - 1).toDouble())
                    cy = (gyImg / sy).coerceIn(0.0, (screenH - 1).toDouble())
                }
            } catch (_: Throwable) {
            } finally {
                fullBmp?.recycle()
            }
        }

        return GroundHit(cx.toFloat(), cy.toFloat(), label) to null
    }

    /** Post-draw `view_canvas` self-critique guardrail (modeled on drawing-mcp / svgloop). */
    fun critiqueDrawing(jpegBytes: ByteArray, subject: String): DrawCritique {
        val subj = subject.trim()
        if (subj.isEmpty() || jpegBytes.isEmpty()) return DrawCritique(false, 0, "critique_skipped", "")
        val prompt =
            "Inspect the drawn artwork/text on the canvas for target: \"$subj\".\n" +
                "Check clarity, stroke continuity, alignment, and whether it spilled onto toolbars.\n" +
                "Return STRICT JSON ONLY:\n" +
                "{\"looksGood\":true,\"score\":8,\"critique\":\"short factual assessment\",\"fixHint\":\"next fix or empty\"}"
        val (obj, err) = callJson(jpegBytes, prompt, 0.0)
        if (obj == null) return DrawCritique(false, 0, "critique_unavailable (${err.orEmpty()})", "")
        val good = obj.optBoolean("looksGood", false)
        val score = obj.optInt("score", if (good) 7 else 4).coerceIn(0, 10)
        return DrawCritique(
            looksGood = good,
            score = score,
            critique = obj.optString("critique", "").trim().take(140),
            fixHint = obj.optString("fixHint", "").trim().take(120),
        )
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
