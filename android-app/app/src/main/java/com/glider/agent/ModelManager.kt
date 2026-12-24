package com.glider.agent

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Multi-Model Registry, Compatibility Matrix & Smart Fallback Manager for Glider Android.
 *
 * Strictly separates models by verified Google Gemini API surface compatibility:
 *  - LIVE track (`BidiGenerateContent` WebSocket): native audio I/O + video + function calling
 *      1. gemini-4-live                  (default primary)
 *      2. gemini-live-1                  (GA upgrade; user-only context seeding on Bidi WS)
 *      3. gemini-3.8-live                (previous-gen; NO thinkingLevel)
 *      4. gemini-3.1-flash-live-preview  (legacy preview; sync tools only)
 *  - REST track (`generateContent`): vision grounding, verify_action, AI sketching
 *      1. gemini-helium                  (default primary; thinkingLevel='minimal')
 *      2. gemini-4-hydrogen              (fallback 1; thinkingLevel='low', no 'minimal')
 *      3. gemini-3.5-flash-lite          (fallback 2; fast thinkingLevel='minimal')
 *      4. gemini-3.8-flash               (fallback 3; thinkingLevel='low')
 */
object ModelManager {

    enum class Track { LIVE, REST }

    data class ModelSpec(
        val id: String,
        val displayName: String,
        val track: Track,
        val supportsLiveWs: Boolean,
        val supportsAudioOut: Boolean,
        val supportsVideo: Boolean,
        val supportsTools: Boolean,
        val supportsThinkingLevel: Boolean = false,
        val syncToolsOnly: Boolean = false,
        val fastThinkingLevel: String = "",
        val badge: String = "",
        val note: String = "",
    )

    data class SwitchEvent(
        val time: String,
        val track: Track,
        val fromModel: String,
        val toModel: String,
        val reason: String,
    )

    data class ClassifiedError(
        val kind: String, // "fatal" | "quota" | "temporary" | "unsupported" | "other"
        val reason: String,
        val cooldownMs: Long,
    )

    const val DEFAULT_LIVE_PRIMARY = "gemini-4-live"
    val DEFAULT_LIVE_FALLBACKS = listOf("gemini-live-1", "gemini-3.8-live", "gemini-3.1-flash-live-preview")
    const val DEFAULT_REST_PRIMARY = "gemini-3.5-flash-lite"
    val DEFAULT_REST_FALLBACKS = listOf("gemini-helium", "gemini-4-hydrogen", "gemini-3.8-flash")

    val BUILTIN_LIVE_MODELS: List<ModelSpec> = listOf(
        ModelSpec(
            id = "gemini-4-live",
            displayName = "Gemini 4 Live",
            track = Track.LIVE,
            supportsLiveWs = true,
            supportsAudioOut = true,
            supportsVideo = true,
            supportsTools = true,
            supportsThinkingLevel = true,
            badge = "WS · Audio · Video · Tools",
            note = "Default fast BidiGenerateContent model (Free & Paid tiers).",
        ),
        ModelSpec(
            id = "gemini-live-1",
            displayName = "Gemini Live 1",
            track = Track.LIVE,
            supportsLiveWs = true,
            supportsAudioOut = true,
            supportsVideo = true,
            supportsTools = true,
            supportsThinkingLevel = true,
            badge = "WS · Audio · Video · Tools · GA",
            note = "Recommended GA upgrade; separate RPM/TPM quota bucket.",
        ),
        ModelSpec(
            id = "gemini-3.8-live",
            displayName = "Gemini 3.8 Live",
            track = Track.LIVE,
            supportsLiveWs = true,
            supportsAudioOut = true,
            supportsVideo = true,
            supportsTools = true,
            supportsThinkingLevel = false,
            badge = "WS · Audio · Video · Tools",
            note = "Previous-gen Live model (no thinkingLevel, 30 voices).",
        ),
        ModelSpec(
            id = "gemini-3.1-flash-live-preview",
            displayName = "Gemini 3.1 Flash Live",
            track = Track.LIVE,
            supportsLiveWs = true,
            supportsAudioOut = true,
            supportsVideo = false,
            supportsTools = true,
            supportsThinkingLevel = false,
            syncToolsOnly = true,
            badge = "WS · Legacy · Sync Tools",
            note = "Legacy preview (sync tools only; shutdown Mar 31, 2027).",
        ),
    )

    val BUILTIN_REST_MODELS: List<ModelSpec> = listOf(
        ModelSpec(
            id = "gemini-helium",
            displayName = "Gemini Helium",
            track = Track.REST,
            supportsLiveWs = false,
            supportsAudioOut = false,
            supportsVideo = true,
            supportsTools = true,
            supportsThinkingLevel = true,
            fastThinkingLevel = "minimal",
            badge = "REST · Vision · JSON · Tools",
            note = "Primary vision/verify/sketch model (no Live WS audio).",
        ),
        ModelSpec(
            id = "gemini-4-hydrogen",
            displayName = "Gemini 4 Hydrogen",
            track = Track.REST,
            supportsLiveWs = false,
            supportsAudioOut = false,
            supportsVideo = true,
            supportsTools = true,
            supportsThinkingLevel = true,
            fastThinkingLevel = "low",
            badge = "REST · Vision · JSON · Tools",
            note = "Fallback 1 for vision/verify/sketch (no Live WS; min: low).",
        ),
        ModelSpec(
            id = "gemini-3.5-flash-lite",
            displayName = "Gemini 3.5 Flash-Lite",
            track = Track.REST,
            supportsLiveWs = false,
            supportsAudioOut = false,
            supportsVideo = true,
            supportsTools = true,
            supportsThinkingLevel = true,
            fastThinkingLevel = "minimal",
            badge = "REST · Fast Vision · JSON",
            note = "Ultra-fast sub-second fallback for grounding & verification.",
        ),
        ModelSpec(
            id = "gemini-3.8-flash",
            displayName = "Gemini 3.8 Flash",
            track = Track.REST,
            supportsLiveWs = false,
            supportsAudioOut = false,
            supportsVideo = true,
            supportsTools = true,
            supportsThinkingLevel = true,
            fastThinkingLevel = "low",
            badge = "REST · Vision · JSON",
            note = "Secondary flash fallback for grounding & AI sketching.",
        ),
    )

    private const val PREFS_NAME = "glider_prefs"
    private val lock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val cooldownUntilMs = mutableMapOf<String, Long>()
    private val availability = mutableMapOf<String, String>()
    private val switchHistory = ArrayDeque<SwitchEvent>()
    private var loaded = false

    @Volatile
    var livePrimary: String = DEFAULT_LIVE_PRIMARY
        private set
    @Volatile
    var restPrimary: String = DEFAULT_REST_PRIMARY
        private set
    @Volatile
    var activeLiveModel: String = DEFAULT_LIVE_PRIMARY
        private set
    @Volatile
    var activeRestModel: String = DEFAULT_REST_PRIMARY
        private set
    @Volatile
    var lastLiveReason: String = "Ready"
        private set
    @Volatile
    var lastRestReason: String = "Ready"
        private set
    @Volatile
    var autoFallback: Boolean = true
        private set
    @Volatile
    var autoReturnPrimary: Boolean = true
        private set

    private var liveFallbacks: MutableList<String> = DEFAULT_LIVE_FALLBACKS.toMutableList()
    private var restFallbacks: MutableList<String> = DEFAULT_REST_FALLBACKS.toMutableList()
    private var customLiveModels: MutableList<String> = mutableListOf()
    private var customRestModels: MutableList<String> = mutableListOf()

    @Volatile
    var onChanged: (() -> Unit)? = null

    private fun notifyChanged() {
        mainHandler.post { onChanged?.invoke() }
    }

    private fun nowClock(): String = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())

    fun normalizeId(raw: String): String =
        raw.trim().removePrefix("models/").trim()

    fun fullModelName(raw: String): String {
        val mid = normalizeId(raw)
        return if (mid.isNotEmpty()) "models/$mid" else ""
    }

    private fun parseCsv(raw: String?, defaultList: List<String>): List<String> {
        if (raw == null) return defaultList
        return raw.split(",").map { normalizeId(it) }
            .filter { it.isNotEmpty() && !it.contains(" ") && !it.contains("/") }
            .distinct()
    }

    fun ensureLoaded(context: Context) {
        synchronized(lock) {
            if (loaded) return
            loaded = true
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            customLiveModels = parseCsv(prefs.getString("custom_live_models", ""), emptyList()).toMutableList()
            customRestModels = parseCsv(prefs.getString("custom_rest_models", ""), emptyList()).toMutableList()
            val validLive = (BUILTIN_LIVE_MODELS.map { it.id } + customLiveModels).toSet()
            val validRest = (BUILTIN_REST_MODELS.map { it.id } + customRestModels).toSet()
            val lp = normalizeId(prefs.getString("live_primary_model", DEFAULT_LIVE_PRIMARY).orEmpty())
            val rp = normalizeId(prefs.getString("rest_primary_model", DEFAULT_REST_PRIMARY).orEmpty())
            livePrimary = if (lp in validLive) lp else DEFAULT_LIVE_PRIMARY
            restPrimary = if (rp in validRest) rp else DEFAULT_REST_PRIMARY
            liveFallbacks = parseCsv(prefs.getString("live_fallback_order", null), DEFAULT_LIVE_FALLBACKS)
                .filter { it in validLive && it != livePrimary }.toMutableList()
            restFallbacks = parseCsv(prefs.getString("rest_fallback_order", null), DEFAULT_REST_FALLBACKS)
                .filter { it in validRest && it != restPrimary }.toMutableList()
            autoFallback = prefs.getBoolean("auto_fallback", true)
            autoReturnPrimary = prefs.getBoolean("auto_return_primary", true)
            activeLiveModel = livePrimary
            activeRestModel = restPrimary
        }
    }

    private fun persist(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        synchronized(lock) {
            prefs.edit()
                .putString("live_primary_model", livePrimary)
                .putString("live_fallback_order", liveFallbacks.joinToString(","))
                .putString("rest_primary_model", restPrimary)
                .putString("rest_fallback_order", restFallbacks.joinToString(","))
                .putBoolean("auto_fallback", autoFallback)
                .putBoolean("auto_return_primary", autoReturnPrimary)
                .putString("custom_live_models", customLiveModels.joinToString(","))
                .putString("custom_rest_models", customRestModels.joinToString(","))
                .apply()
        }
    }

    fun allModels(track: Track): List<ModelSpec> = synchronized(lock) {
        if (track == Track.LIVE) {
            val custom = customLiveModels.filter { cid -> BUILTIN_LIVE_MODELS.none { it.id == cid } }.map {
                ModelSpec(it, it, Track.LIVE, true, true, true, true, false, false, "", "WS · Custom", "User-added Live API model.")
            }
            BUILTIN_LIVE_MODELS + custom
        } else {
            val custom = customRestModels.filter { cid -> BUILTIN_REST_MODELS.none { it.id == cid } }.map {
                ModelSpec(it, it, Track.REST, false, false, true, true, false, false, "", "REST · Custom", "User-added generateContent model.")
            }
            BUILTIN_REST_MODELS + custom
        }
    }

    fun getSpec(modelId: String): ModelSpec? {
        val mid = normalizeId(modelId)
        return (allModels(Track.LIVE) + allModels(Track.REST)).firstOrNull { it.id == mid }
    }

    fun displayName(modelId: String): String = getSpec(modelId)?.displayName ?: normalizeId(modelId)

    fun restThinkingConfig(modelId: String): JSONObject? {
        val level = getSpec(modelId)?.fastThinkingLevel.orEmpty()
        return if (level.isNotEmpty()) JSONObject().put("thinkingLevel", level) else null
    }

    fun classifyError(httpCode: Int?, message: String): ClassifiedError {
        val msg = message.trim()
        val low = msg.lowercase()
        if (httpCode in listOf(401, 403) || listOf(
                "api_key_invalid", "invalid api key", "api key not valid",
                "permission_denied", "permission denied", "unauthenticated",
                "unauthorized", "forbidden", "http 401", "http 403"
            ).any { low.contains(it) }
        ) {
            return ClassifiedError("fatal", msg.take(120).ifEmpty { "HTTP $httpCode auth error" }, 0L)
        }
        if (httpCode == 429 || listOf(
                "resource_exhausted", "quota", "rate limit", "rate_limit",
                "too many requests", "too_many_requests", "limit exceeded", "exhausted", "http 429"
            ).any { low.contains(it) }
        ) {
            val cool = if (low.contains("per day") || low.contains("rpd") || low.contains("daily")) 300_000L else 90_000L
            val tag = if (httpCode == 429 || low.contains("quota")) "quota exceeded (429)" else "rate limit reached"
            return ClassifiedError("quota", tag, cool)
        }
        if (httpCode == 404 || listOf(
                "not found", "does not exist", "not supported", "unknown model", "unsupported model", "http 404"
            ).any { low.contains(it) }
        ) {
            return ClassifiedError("unsupported", "model unavailable or unsupported", 600_000L)
        }
        if (httpCode in listOf(500, 502, 503, 504) || listOf(
                "unavailable", "overloaded", "temporarily", "timed out", "timeout",
                "internal error", "server error", "connection reset", "1011", "1013"
            ).any { low.contains(it) }
        ) {
            return ClassifiedError("temporary", "temporary service error", 30_000L)
        }
        return ClassifiedError("other", msg.take(90).ifEmpty { "connection error" }, 20_000L)
    }

    fun setPrimary(context: Context, track: Track, modelId: String, reason: String = "Manual selection"): Pair<Boolean, String> {
        val mid = normalizeId(modelId)
        if (track == Track.LIVE && BUILTIN_REST_MODELS.any { it.id == mid }) {
            return false to "${displayName(mid)} is REST-only (no Live WebSocket audio)."
        }
        val valid = allModels(track).map { it.id }
        if (mid !in valid) return false to "Unknown model: $mid"
        synchronized(lock) {
            if (track == Track.LIVE) {
                val old = livePrimary
                livePrimary = mid
                liveFallbacks.remove(mid)
                if (old != mid && old in valid && old !in liveFallbacks) liveFallbacks.add(0, old)
                val prevActive = activeLiveModel
                activeLiveModel = mid
                lastLiveReason = reason
                if (prevActive != mid) recordSwitchLocked(track, prevActive, mid, reason)
            } else {
                val old = restPrimary
                restPrimary = mid
                restFallbacks.remove(mid)
                if (old != mid && old in valid && old !in restFallbacks) restFallbacks.add(0, old)
                val prevActive = activeRestModel
                activeRestModel = mid
                lastRestReason = reason
                if (prevActive != mid) recordSwitchLocked(track, prevActive, mid, reason)
            }
            cooldownUntilMs.remove(mid)
        }
        persist(context)
        notifyChanged()
        return true to mid
    }

    fun moveFallback(context: Context, track: Track, modelId: String, delta: Int) {
        val mid = normalizeId(modelId)
        synchronized(lock) {
            val list = if (track == Track.LIVE) liveFallbacks else restFallbacks
            val i = list.indexOf(mid)
            if (i < 0) return
            val j = (i + delta).coerceIn(0, list.size - 1)
            if (i == j) return
            val tmp = list[i]
            list[i] = list[j]
            list[j] = tmp
        }
        persist(context)
        notifyChanged()
    }

    fun addCustomModel(context: Context, rawId: String, track: Track): Pair<Boolean, String> {
        val mid = normalizeId(rawId)
        if (mid.isEmpty() || mid.contains(" ") || mid.contains("/")) {
            return false to "Enter a valid model ID without spaces or slashes."
        }
        if (track == Track.LIVE && BUILTIN_REST_MODELS.any { it.id == mid }) {
            return false to "$mid does not support Live WebSocket audio streaming."
        }
        synchronized(lock) {
            if (track == Track.LIVE) {
                if (mid !in customLiveModels && BUILTIN_LIVE_MODELS.none { it.id == mid }) customLiveModels.add(mid)
                if (mid != livePrimary && mid !in liveFallbacks) liveFallbacks.add(mid)
            } else {
                if (mid !in customRestModels && BUILTIN_REST_MODELS.none { it.id == mid }) customRestModels.add(mid)
                if (mid != restPrimary && mid !in restFallbacks) restFallbacks.add(mid)
            }
        }
        persist(context)
        notifyChanged()
        return true to mid
    }

    fun updateToggles(context: Context, fallbackOn: Boolean, returnOn: Boolean) {
        synchronized(lock) {
            autoFallback = fallbackOn
            autoReturnPrimary = returnOn
        }
        persist(context)
        notifyChanged()
    }

    fun getFallbacks(track: Track): List<String> = synchronized(lock) {
        if (track == Track.LIVE) liveFallbacks.toList() else restFallbacks.toList()
    }

    fun orderedChain(track: Track): List<String> = synchronized(lock) {
        val primary = if (track == Track.LIVE) livePrimary else restPrimary
        val fbs = if (track == Track.LIVE) liveFallbacks else restFallbacks
        if (!autoFallback) return@synchronized listOf(primary)
        (listOf(primary) + fbs).distinct()
    }

    fun pickCandidates(track: Track, exclude: Set<String> = emptySet()): List<String> {
        val chain = orderedChain(track)
        val now = System.currentTimeMillis()
        synchronized(lock) {
            val ready = chain.filter {
                it !in exclude && (cooldownUntilMs[it] ?: 0L) <= now && availability[it] != "unavailable"
            }
            if (ready.isNotEmpty()) return ready
            val fallback = chain.filter { it !in exclude && availability[it] != "unavailable" }
                .minByOrNull { cooldownUntilMs[it] ?: 0L }
            return if (fallback != null) listOf(fallback) else emptyList()
        }
    }

    fun cooldownRemainingSec(modelId: String): Int {
        val until = synchronized(lock) { cooldownUntilMs[normalizeId(modelId)] ?: 0L }
        return ((until - System.currentTimeMillis()) / 1000L).toInt().coerceAtLeast(0)
    }

    fun statusLabel(modelId: String): String {
        val rem = cooldownRemainingSec(modelId)
        if (rem > 0) return "Cooldown ${rem}s"
        val av = synchronized(lock) { availability[normalizeId(modelId)] ?: "unknown" }
        return when (av) {
            "available" -> "Available"
            "unavailable" -> "Not listed"
            else -> "Ready"
        }
    }

    fun markError(track: Track, modelId: String, httpCode: Int?, message: String): ClassifiedError {
        val mid = normalizeId(modelId)
        val info = classifyError(httpCode, message)
        if (info.kind != "fatal") {
            synchronized(lock) {
                cooldownUntilMs[mid] = System.currentTimeMillis() + info.cooldownMs
                if (info.kind == "unsupported") availability[mid] = "unavailable"
            }
            notifyChanged()
        }
        return info
    }

    fun markActive(track: Track, modelId: String, reason: String = "") {
        val mid = normalizeId(modelId)
        synchronized(lock) {
            if (track == Track.LIVE) {
                val prev = activeLiveModel
                activeLiveModel = mid
                if (reason.isNotEmpty()) lastLiveReason = reason
                if (prev != mid) recordSwitchLocked(track, prev, mid, reason.ifEmpty { "Model switched" })
            } else {
                val prev = activeRestModel
                activeRestModel = mid
                if (reason.isNotEmpty()) lastRestReason = reason
                if (prev != mid) recordSwitchLocked(track, prev, mid, reason.ifEmpty { "Model switched" })
            }
        }
        notifyChanged()
    }

    fun clearCooldown(modelId: String) {
        synchronized(lock) { cooldownUntilMs.remove(normalizeId(modelId)) }
        notifyChanged()
    }

    fun shouldAutoReturn(track: Track, currentModel: String): String? {
        val cur = normalizeId(currentModel)
        val now = System.currentTimeMillis()
        synchronized(lock) {
            if (!autoReturnPrimary) return null
            val primary = if (track == Track.LIVE) livePrimary else restPrimary
            if (cur == primary) return null
            if (availability[primary] == "unavailable") return null
            if ((cooldownUntilMs[primary] ?: 0L) <= now) return primary
        }
        return null
    }

    private fun recordSwitchLocked(track: Track, fromId: String, toId: String, reason: String) {
        switchHistory.addLast(
            SwitchEvent(nowClock(), track, displayName(fromId), displayName(toId), reason.take(110))
        )
        while (switchHistory.size > 30) switchHistory.removeFirst()
    }

    fun getSwitchHistory(): List<SwitchEvent> = synchronized(lock) { switchHistory.toList() }

    /** Probes GET /v1beta/models to check which configured models are accessible with [apiKey]. */
    fun checkAvailability(apiKey: String, onDone: (Boolean, String) -> Unit) {
        val key = apiKey.trim()
        if (key.isEmpty()) {
            mainHandler.post { onDone(false, "Missing Gemini API key.") }
            return
        }
        Thread({
            val client = OkHttpClient.Builder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .build()
            val url = "https://generativelanguage.googleapis.com/v1beta/models?key=${Uri.encode(key)}&pageSize=100"
            try {
                client.newCall(Request.Builder().url(url).get().build()).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        val info = classifyError(resp.code, raw.take(200))
                        mainHandler.post { onDone(false, "Model check failed (${info.kind}): ${info.reason}") }
                        return@Thread
                    }
                    val arr = JSONObject(raw).optJSONArray("models")
                    val found = mutableSetOf<String>()
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val nm = arr.optJSONObject(i)?.optString("name", "").orEmpty()
                            if (nm.isNotEmpty()) found.add(normalizeId(nm))
                        }
                    }
                    var availCount = 0
                    val all = allModels(Track.LIVE) + allModels(Track.REST)
                    synchronized(lock) {
                        for (spec in all) {
                            val ok = spec.id in found
                            availability[spec.id] = if (ok) "available" else "unavailable"
                            if (ok) {
                                availCount++
                                cooldownUntilMs.remove(spec.id)
                            }
                        }
                    }
                    notifyChanged()
                    mainHandler.post { onDone(true, "Verified $availCount/${all.size} configured models on your API key.") }
                }
            } catch (e: Exception) {
                mainHandler.post { onDone(false, "Model check error: ${e.message ?: "failed"}") }
            }
        }, "GliderModelCheck").start()
    }
}
