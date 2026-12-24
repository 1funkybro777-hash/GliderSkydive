package com.glider.agent

import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.BatteryManager
import android.provider.Settings
import android.view.KeyEvent
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.pow

/**
 * Lightweight native Android System & Productivity Plugin (0 KB extra dependencies):
 * - Volume control (up/down/set/mute)
 * - Media playback keys (play/pause, next, prev)
 * - Flashlight torch toggle (CameraManager)
 * - Battery + RAM status
 * - Clipboard get/set
 * - Quick Settings shortcuts (wifi, bluetooth, display)
 * - Safe pure-Kotlin arithmetic calculator
 * - Active plugin registry summary
 */
object GliderSystemPlugin {

    fun listPlugins(): JSONArray = JSONArray()
        .put(JSONObject().put("id", "drawing").put("name", "SmoothDraw & VectorText"))
        .put(JSONObject().put("id", "accessibility").put("name", "Instant Accessibility Grounding"))
        .put(JSONObject().put("id", "vision").put("name", "Gemini 3.5 Flash-Lite Grounder"))
        .put(JSONObject().put("id", "system").put("name", "Volume, Media, Torch, Clipboard & Calc"))

    fun handleAction(context: Context, action: String, value: String = ""): JSONObject {
        val act = action.lowercase().trim()
        val valTrim = value.trim()
        val res = JSONObject()
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

        return try {
            when (act) {
                "volume_up" -> {
                    audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                    res.put("status", "ok").put("action", act)
                }
                "volume_down" -> {
                    audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                    res.put("status", "ok").put("action", act)
                }
                "volume_mute" -> {
                    audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI)
                    res.put("status", "ok").put("action", act)
                }
                "volume_set" -> {
                    val pct = (valTrim.toFloatOrNull() ?: 50f).coerceIn(0f, 100f)
                    val maxVol = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    val target = ((pct / 100f) * maxVol).toInt().coerceIn(0, maxVol)
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, AudioManager.FLAG_SHOW_UI)
                    res.put("status", "ok").put("volume_percent", pct.toInt())
                }
                "media_play_pause" -> dispatchMediaKey(audio, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, res, act)
                "media_next" -> dispatchMediaKey(audio, KeyEvent.KEYCODE_MEDIA_NEXT, res, act)
                "media_prev" -> dispatchMediaKey(audio, KeyEvent.KEYCODE_MEDIA_PREVIOUS, res, act)
                "flashlight_on" -> setTorch(context, true, res)
                "flashlight_off" -> setTorch(context, false, res)
                "clipboard_get" -> {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val text = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                    res.put("status", "ok").put("text", text.take(2000))
                }
                "clipboard_set" -> {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("Glider", valTrim))
                    res.put("status", "ok").put("length", valTrim.length)
                }
                "wifi_settings" -> openSettings(context, Settings.ACTION_WIFI_SETTINGS, res, act)
                "bluetooth_settings" -> openSettings(context, Settings.ACTION_BLUETOOTH_SETTINGS, res, act)
                "display_settings" -> openSettings(context, Settings.ACTION_DISPLAY_SETTINGS, res, act)
                "status" -> {
                    val bmIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                    val level = bmIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                    val scale = bmIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
                    val pct = if (level >= 0 && scale > 0) (level * 100 / scale) else -1
                    val plugged = (bmIntent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
                    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                    val mi = ActivityManager.MemoryInfo()
                    am.getMemoryInfo(mi)
                    res.put("status", "ok")
                        .put("battery_percent", pct)
                        .put("charging", plugged)
                        .put("ram_free_mb", mi.availMem / (1024L * 1024L))
                        .put("plugins", listPlugins())
                }
                "calc" -> {
                    val out = safeCalc(valTrim)
                    val formatted: Any = if (out % 1.0 == 0.0) out.toLong() else String.format("%.6f", out).trimEnd('0').trimEnd('.')
                    res.put("status", "ok").put("expression", valTrim).put("result", formatted)
                }
                "list_plugins" -> res.put("status", "ok").put("plugins", listPlugins())
                else -> res.put("error", "unknown_system_action:$act")
            }
        } catch (e: Exception) {
            res.put("error", e.message ?: "system_action_failed")
        }
    }

    private fun dispatchMediaKey(audio: AudioManager, keyCode: Int, res: JSONObject, act: String): JSONObject {
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        return res.put("status", "ok").put("action", act)
    }

    private fun setTorch(context: Context, on: Boolean, res: JSONObject): JSONObject {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val camId = cm.cameraIdList.firstOrNull { id ->
            cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return res.put("error", "no_flashlight")
        cm.setTorchMode(camId, on)
        return res.put("status", "ok").put("flashlight", on)
    }

    private fun openSettings(context: Context, settingsAction: String, res: JSONObject, act: String): JSONObject {
        val intent = Intent(settingsAction).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return res.put("status", "ok").put("action", act)
    }

    /** Minimal safe recursive-descent arithmetic parser (+ - * / ^ parentheses). */
    fun safeCalc(expr: String): Double {
        val s = expr.replace(" ", "")
        if (s.isEmpty()) throw IllegalArgumentException("empty_expression")
        var pos = 0

        fun peek(): Char = if (pos < s.length) s[pos] else '\u0000'
        fun eat(expected: Char): Boolean {
            if (peek() == expected) {
                pos++
                return true
            }
            return false
        }

        lateinit var parseExpr: () -> Double
        lateinit var parseTerm: () -> Double
        lateinit var parsePower: () -> Double
        lateinit var parseFactor: () -> Double

        parseExpr = {
            var x = parseTerm()
            var more = true
            while (more) {
                when {
                    eat('+') -> x += parseTerm()
                    eat('-') -> x -= parseTerm()
                    else -> more = false
                }
            }
            x
        }
        parseTerm = {
            var x = parsePower()
            var more = true
            while (more) {
                when {
                    eat('*') -> x *= parsePower()
                    eat('/') -> x /= parsePower()
                    else -> more = false
                }
            }
            x
        }
        parsePower = {
            val base = parseFactor()
            if (eat('^')) base.pow(parsePower().coerceIn(-100.0, 100.0)) else base
        }
        parseFactor = {
            when {
                eat('+') -> parseFactor()
                eat('-') -> -parseFactor()
                eat('(') -> {
                    val v = parseExpr()
                    if (!eat(')')) throw IllegalArgumentException("missing_paren")
                    v
                }
                peek().isDigit() || peek() == '.' -> {
                    val start = pos
                    while (peek().isDigit() || peek() == '.') pos++
                    s.substring(start, pos).toDouble()
                }
                else -> throw IllegalArgumentException("unexpected_char:${peek()}")
            }
        }

        val result = parseExpr()
        if (pos != s.length) throw IllegalArgumentException("trailing_input")
        return result
    }
}
