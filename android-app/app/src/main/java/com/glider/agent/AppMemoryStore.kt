package com.glider.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Teaching Memory, App Cards & Notetaker Loop for Glider Android.
 *
 * Implements zero-GPU teaching patterns from the PDF architecture guide:
 * 1. App Cards (droidrun/mobilerun + AppAgent docs) — per-app shortcuts & rules.
 * 2. style.md (VBMartino/svgloop) — clean vector/SVG drawing house rules.
 * 3. Notetaker / Reflector trajectory log (Mobile-Agent-v3) — capped JSON log;
 *    sensitive banking/password/OTP packages are NEVER logged.
 */
object AppMemoryStore {

    private const val MAX_NOTES = 40
    private val lock = Any()
    private var loaded = false
    private var memDir: File? = null

    private val defaultCards = linkedMapOf(
        "youtube" to "Prefer open_url('https://www.youtube.com/results?search_query=...') for search. Tap video center to show controls before Settings gear -> Quality -> 1080p, then verify_action.",
        "paint" to "Prefer built-in templates, draw_touch(svg='...'), or draw_text over raw coordinate guesses. Inspect post-draw critique score and retry once if misaligned.",
        "sketch" to "Prefer built-in templates, draw_touch(svg='...'), or draw_text. Check critique score after drawing.",
        "chrome" to "Use open_url for direct navigation. Read Accessibility screen tree before falling back to vision tap_target.",
        "whatsapp" to "Always tap exact contact/message row from read_screen; never send payment/sensitive info without user confirmation.",
        "settings" to "Ask for confirmation before toggling critical system settings or uninstalling apps.",
    )

    private const val DEFAULT_STYLE_MD =
        "# Glider Vector Drawing Style Rules\n" +
            "- Keep strokes centered inside the canvas with >= 8% margin.\n" +
            "- Prefer clean geometric primitives and cubic-Bezier arcs.\n" +
            "- Never include <script>, <style>, <foreignObject>, external URLs, or embedded rasters in SVG.\n" +
            "- Check the post-draw critique score and fix once if clipped or unclear.\n"

    private val cards = linkedMapOf<String, String>()
    private var styleMd: String = DEFAULT_STYLE_MD
    private val notes = ArrayDeque<JSONObject>()

    private fun nowClock(): String = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())

    fun ensureLoaded(context: Context) {
        synchronized(lock) {
            if (loaded) return
            loaded = true
            val dir = File(context.applicationContext.filesDir, "memory").apply { mkdirs() }
            memDir = dir
            cards.clear()
            cards.putAll(defaultCards)

            try {
                val cardsFile = File(dir, "app_cards.json")
                if (cardsFile.exists()) {
                    val obj = JSONObject(cardsFile.readText(Charsets.UTF_8))
                    val keys = obj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next().trim().lowercase()
                        val v = obj.optString(k, "").trim().take(500)
                        if (k.isNotEmpty() && v.isNotEmpty()) cards[k] = v
                    }
                } else {
                    saveCardsLocked()
                }
                val styleFile = File(dir, "style.md")
                if (styleFile.exists()) {
                    val txt = styleFile.readText(Charsets.UTF_8).trim()
                    if (txt.isNotEmpty()) styleMd = txt.take(1500)
                } else {
                    styleFile.writeText(styleMd, Charsets.UTF_8)
                }
                val notesFile = File(dir, "trajectory.json")
                if (notesFile.exists()) {
                    val arr = JSONArray(notesFile.readText(Charsets.UTF_8))
                    val start = (arr.length() - MAX_NOTES).coerceAtLeast(0)
                    for (i in start until arr.length()) {
                        arr.optJSONObject(i)?.let { notes.addLast(it) }
                    }
                }
            } catch (_: Throwable) {
            }
        }
    }

    private fun saveCardsLocked() {
        val dir = memDir ?: return
        try {
            val obj = JSONObject()
            for ((k, v) in cards) obj.put(k, v)
            File(dir, "app_cards.json").writeText(obj.toString(2), Charsets.UTF_8)
        } catch (_: Throwable) {
        }
    }

    private fun saveNotesLocked() {
        val dir = memDir ?: return
        try {
            val arr = JSONArray()
            for (item in notes) arr.put(item)
            File(dir, "trajectory.json").writeText(arr.toString(), Charsets.UTF_8)
        } catch (_: Throwable) {
        }
    }

    fun listCards(context: Context): Map<String, String> {
        ensureLoaded(context)
        return synchronized(lock) { LinkedHashMap(cards) }
    }

    fun saveCard(context: Context, appKey: String, rule: String): Boolean {
        ensureLoaded(context)
        val k = appKey.trim().lowercase()
        val v = rule.trim().take(500)
        if (k.isEmpty() || v.isEmpty()) return false
        synchronized(lock) {
            cards[k] = v
            saveCardsLocked()
        }
        return true
    }

    fun getStyleRules(context: Context): String {
        ensureLoaded(context)
        return synchronized(lock) { styleMd }
    }

    fun saveStyleRules(context: Context, text: String) {
        ensureLoaded(context)
        synchronized(lock) {
            styleMd = text.trim().take(1500).ifEmpty { DEFAULT_STYLE_MD }
            try {
                memDir?.let { File(it, "style.md").writeText(styleMd, Charsets.UTF_8) }
            } catch (_: Throwable) {
            }
        }
    }

    fun recordLesson(
        context: Context,
        pkgOrApp: String,
        tool: String,
        ok: Boolean,
        lesson: String,
        diffPct: Double = 0.0,
        sensitive: Boolean = false,
    ) {
        if (sensitive) return
        ensureLoaded(context)
        val entry = JSONObject()
            .put("t", nowClock())
            .put("app", pkgOrApp.trim().lowercase().take(36).ifEmpty { "android" })
            .put("tool", tool.trim().take(32))
            .put("ok", ok)
            .put("diffPct", Math.round(diffPct * 10.0) / 10.0)
            .put("lesson", lesson.trim().take(140))
        synchronized(lock) {
            notes.addLast(entry)
            while (notes.size > MAX_NOTES) notes.removeFirst()
            saveNotesLocked()
        }
    }

    fun recentLessons(context: Context, limit: Int = 8): List<JSONObject> {
        ensureLoaded(context)
        return synchronized(lock) { notes.toList().takeLast(limit) }
    }

    fun buildPromptContext(context: Context? = null): String {
        if (context != null) ensureLoaded(context)
        return synchronized(lock) {
            val sb = StringBuilder()
            val activeCards = if (cards.isEmpty()) defaultCards else cards
            sb.append("APP CARDS (learned shortcuts):\n")
            activeCards.entries.take(5).forEach { (k, v) ->
                sb.append("- ").append(k).append(": ").append(v).append('\n')
            }
            val fails = notes.toList().takeLast(16).filter { !it.optBoolean("ok", true) }.takeLast(3)
            if (fails.isNotEmpty()) {
                sb.append("RECENT LESSONS (avoid repeating):\n")
                fails.forEach { n ->
                    sb.append("- [").append(n.optString("app")).append("] ")
                        .append(n.optString("tool")).append(": ")
                        .append(n.optString("lesson")).append('\n')
                }
            }
            sb.append("DRAWING RULES:\n").append(styleMd.take(420))
            sb.toString()
        }
    }
}
