package com.glider.agent

import android.content.Context
import android.net.Uri

/**
 * Zero-Latency Local & Offline Command Router for Glider Android.
 *
 * Handles common single-step commands in ~10–50 ms locally with ZERO Gemini API
 * round-trip and ZERO internet requirement (works both when offline and as a
 * fast-path for typed commands even while Live mode is stopped).
 * Returns null when a request needs AI reasoning or live screen vision.
 */
object OfflineCommandRouter {

    data class RouteResult(val handled: Boolean, val summary: String, val offline: Boolean = true)

    private val openAppRe = Regex("^(?:open|launch|start)\\s+([a-z0-9 .+\\-]{2,28})$", RegexOption.IGNORE_CASE)
    private val ytSearchRe = Regex("^(?:(?:play|search|find)\\s+)?(.+?)\\s+(?:on|in|par|pe)\\s+youtube$|^youtube\\s+(?:search\\s+)?(.+)$", RegexOption.IGNORE_CASE)
    private val volSetRe = Regex("^(?:set\\s+)?(?:volume|sound|awaz)\\s+(?:to\\s+|at\\s+)?(\\d{1,3})\\s*%?$", RegexOption.IGNORE_CASE)
    private val calcRe = Regex("^(?:calc(?:ulate)?|math)\\s+([0-9+\\-*/().\\s^]+)$", RegexOption.IGNORE_CASE)

    fun tryExecute(context: Context, rawText: String): RouteResult? {
        val text = rawText.trim()
        if (text.isEmpty()) return null
        val low = text.lowercase().trimEnd('.', '!', '?')

        // Volume
        when (low) {
            "volume up", "increase volume", "louder", "awaz badhao" -> {
                GliderSystemPlugin.handleAction(context, "volume_up")
                return RouteResult(true, "Volume up")
            }
            "volume down", "decrease volume", "quieter", "awaz kam karo" -> {
                GliderSystemPlugin.handleAction(context, "volume_down")
                return RouteResult(true, "Volume down")
            }
            "mute", "unmute", "toggle mute", "volume mute" -> {
                GliderSystemPlugin.handleAction(context, "volume_mute")
                return RouteResult(true, "Toggled mute")
            }
        }
        volSetRe.matchEntire(low)?.let { m ->
            val pct = m.groupValues[1].toIntOrNull()?.coerceIn(0, 100) ?: return@let
            GliderSystemPlugin.handleAction(context, "volume_set", pct.toString())
            return RouteResult(true, "Volume set to $pct%")
        }

        // Flashlight / Torch
        if (low in setOf("flashlight on", "torch on", "turn on flashlight", "turn on torch", "light on")) {
            val r = GliderSystemPlugin.handleAction(context, "flashlight_on")
            return RouteResult(true, if (r.has("error")) "No flashlight available" else "Flashlight ON")
        }
        if (low in setOf("flashlight off", "torch off", "turn off flashlight", "turn off torch", "light off")) {
            val r = GliderSystemPlugin.handleAction(context, "flashlight_off")
            return RouteResult(true, if (r.has("error")) "No flashlight available" else "Flashlight OFF")
        }

        // Media keys
        when (low) {
            "pause", "play", "play pause", "resume", "pause music", "play music" -> {
                GliderSystemPlugin.handleAction(context, "media_play_pause")
                return RouteResult(true, "Toggled play/pause")
            }
            "next song", "next track", "skip song" -> {
                GliderSystemPlugin.handleAction(context, "media_next")
                return RouteResult(true, "Next track")
            }
            "previous song", "prev song", "previous track" -> {
                GliderSystemPlugin.handleAction(context, "media_prev")
                return RouteResult(true, "Previous track")
            }
        }

        // Settings shortcuts
        when (low) {
            "wifi", "wifi settings", "open wifi" -> {
                GliderSystemPlugin.handleAction(context, "wifi_settings")
                return RouteResult(true, "Opened Wi-Fi settings")
            }
            "bluetooth", "bluetooth settings", "open bluetooth" -> {
                GliderSystemPlugin.handleAction(context, "bluetooth_settings")
                return RouteResult(true, "Opened Bluetooth settings")
            }
            "display settings", "brightness settings", "open display" -> {
                GliderSystemPlugin.handleAction(context, "display_settings")
                return RouteResult(true, "Opened Display settings")
            }
        }

        // System status (battery & RAM)
        if (low in setOf("battery", "battery status", "status", "ram")) {
            val r = GliderSystemPlugin.handleAction(context, "status")
            val pct = r.optInt("battery_percent", -1)
            val ram = r.optLong("ram_free_mb", 0L)
            return RouteResult(true, "Battery $pct% · Free RAM ${ram} MB")
        }

        // Safe calculator
        calcRe.matchEntire(text)?.let { m ->
            val r = GliderSystemPlugin.handleAction(context, "calc", m.groupValues[1])
            if (r.has("result")) return RouteResult(true, "= ${r.optString("result")}")
        }

        // Offline navigation (if Accessibility enabled)
        GliderAccessibilityService.instance?.let { acc ->
            when (low) {
                "go home", "home" -> {
                    acc.pressHome()
                    return RouteResult(true, "Home")
                }
                "go back", "back" -> {
                    acc.pressBack()
                    return RouteResult(true, "Back")
                }
                "notifications", "open notifications" -> {
                    acc.openNotifications()
                    return RouteResult(true, "Notifications")
                }
                "quick settings" -> {
                    acc.openQuickSettings()
                    return RouteResult(true, "Quick settings")
                }
            }

            // Direct YouTube search
            ytSearchRe.matchEntire(text)?.let { m ->
                val q = m.groupValues[1].ifBlank { m.groupValues[2] }.trim()
                if (q.length >= 2 && q.lowercase() !in setOf("open", "launch")) {
                    val url = "https://www.youtube.com/results?search_query=${Uri.encode(q)}"
                    if (acc.openUrl(url)) {
                        return RouteResult(true, "Opened YouTube search: $q", offline = false)
                    }
                }
            }

            // Instant local app launch
            openAppRe.matchEntire(low)?.let { m ->
                val target = m.groupValues[1].trim()
                val words = target.split(" ")
                if (words.none { it in setOf("and", "then", "aur", "par", "play", "search", "find", "draw") }) {
                    if (acc.openApp(target)) {
                        return RouteResult(true, "Opened $target")
                    }
                }
            }
        }

        return null
    }
}
