package com.glider.agent

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.PointF
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.ImageReader
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.content.ClipData
import android.content.ClipboardManager
import android.media.AudioManager
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * High-speed background Foreground Service for Glider powered by `models/gemini-4-live`
 * with fast synchronous BLOCKING mode (fallback `models/gemini-live-1`):
 * - Continuous 720px JPEG live screen feed (RAM-only, zero retention) + instant post-action frame push.
 * - Permission-based confirmation gate (uninstall, app_info, system settings, sensitive packages).
 * - Fast single-pass visual action verification (`verify_action`) + before/after screen change checks.
 * - Structured Task History (completed / failed / pending / cancelled with timestamps) + undo stack.
 */
class GliderAgentService : Service() {

    data class HistoryEntry(
        val id: Int,
        val time: String,
        val tool: String,
        val detail: String,
        val status: String,
        val undoable: Boolean = false,
    )

    private data class PendingAction(
        val id: Int,
        val name: String,
        val args: JSONObject,
        val summary: String,
        val sensitive: Boolean,
        val createdAtMs: Long,
    )

    private sealed class UndoItem(val label: String) {
        class Volume(val previous: Int) : UndoItem("Restore volume")
        class Clipboard(val previous: String) : UndoItem("Restore clipboard")
    }

    companion object {
        private const val TAG = "GliderService"
        const val ACTION_START = "com.glider.agent.ACTION_START"
        const val ACTION_STOP = "com.glider.agent.ACTION_STOP"
        const val ACTION_SEND_TEXT = "com.glider.agent.ACTION_SEND_TEXT"
        const val ACTION_TOGGLE_MUTE = "com.glider.agent.ACTION_TOGGLE_MUTE"
        const val ACTION_APPROVE_PENDING = "com.glider.agent.ACTION_APPROVE_PENDING"
        const val ACTION_DISMISS_PENDING = "com.glider.agent.ACTION_DISMISS_PENDING"
        const val ACTION_UNDO_LAST = "com.glider.agent.ACTION_UNDO_LAST"
        const val ACTION_SWITCH_MODEL = "com.glider.agent.ACTION_SWITCH_MODEL"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val EXTRA_SPEAK_REPLIES = "speak_replies"
        const val EXTRA_SHARE_SCREEN = "share_screen"
        const val EXTRA_PLANNING = "planning"
        const val EXTRA_TEACHING_MODE = "teaching_mode"
        const val EXTRA_CONFIRM_SENSITIVE = "confirm_sensitive"
        const val EXTRA_SPEED_MODE = "speed_mode"
        const val EXTRA_CUSTOM_INSTRUCTIONS = "custom_instructions"
        const val EXTRA_TEXT_COMMAND = "text_command"
        const val EXTRA_PENDING_ID = "pending_id"
        const val EXTRA_MODEL_ID = "model_id"
        const val EXTRA_SCREEN_QUALITY = "screen_quality"

        private const val CHANNEL_ID = "glider_live_channel"
        private const val NOTIF_ID = 1001

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var micMuted: Boolean = false
            private set

        @Volatile
        var onHistoryChanged: (() -> Unit)? = null

        private val historyLock = Any()
        private var historySeq = 0
        private val taskHistory = ArrayDeque<HistoryEntry>()
        private val pendingActions = LinkedHashMap<Int, PendingAction>()
        private val undoStack = ArrayDeque<UndoItem>()
        private val uiHandler = Handler(Looper.getMainLooper())

        private fun nowClock(): String = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())

        private fun notifyHistoryChanged() {
            uiHandler.post { onHistoryChanged?.invoke() }
        }

        fun getTaskHistory(): List<HistoryEntry> = synchronized(historyLock) { taskHistory.toList() }

        fun getPendingEntry(): HistoryEntry? = synchronized(historyLock) {
            taskHistory.lastOrNull { it.status == "pending" && pendingActions.containsKey(it.id) }
        }

        fun undoCount(): Int = synchronized(historyLock) { undoStack.size }

        fun clearTaskHistory() {
            synchronized(historyLock) {
                taskHistory.clear()
                pendingActions.clear()
            }
            notifyHistoryChanged()
        }

        private fun addHistory(tool: String, status: String, detail: String, undoable: Boolean = false): Int {
            val id: Int
            synchronized(historyLock) {
                historySeq++
                id = historySeq
                taskHistory.addLast(HistoryEntry(id, nowClock(), tool, detail.take(72), status, undoable))
                while (taskHistory.size > 40) taskHistory.removeFirst()
            }
            notifyHistoryChanged()
            return id
        }

        private fun updateHistory(id: Int, status: String, detail: String? = null, undoable: Boolean? = null) {
            synchronized(historyLock) {
                val idx = taskHistory.indexOfFirst { it.id == id }
                if (idx >= 0) {
                    val cur = taskHistory.elementAt(idx)
                    val list = taskHistory.toMutableList()
                    list[idx] = cur.copy(
                        status = status,
                        detail = (detail ?: cur.detail).take(72),
                        undoable = undoable ?: cur.undoable,
                    )
                    taskHistory.clear()
                    list.forEach { taskHistory.addLast(it) }
                }
            }
            notifyHistoryChanged()
        }

        private fun historyAsJsonArray(): JSONArray {
            val arr = JSONArray()
            getTaskHistory().takeLast(15).forEach { e ->
                arr.put(
                    JSONObject()
                        .put("id", e.id)
                        .put("t", e.time)
                        .put("tool", e.tool)
                        .put("detail", e.detail)
                        .put("status", e.status)
                        .put("undoable", e.undoable)
                )
            }
            return arr
        }
    }

    private var speakReplies = true
    private var shareScreenImages = true
    private var teachingMode = false
    private var confirmSensitive = true
    private var speedMode = "balanced"
    private var screenQuality = "auto"
    private var customInstructions = ""

    private var overlay: GliderOverlayManager? = null
    private var geminiClient: GeminiLiveClient? = null
    private var sketchClient: GeminiPlannerClient? = null
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var projectionCallback: MediaProjection.Callback? = null
    private var captureThread: HandlerThread? = null
    private var micThread: Thread? = null
    private var actionExecutor: ExecutorService? = null

    private var screenW = 1080
    private var screenH = 2400
    @Volatile
    private var lastFrameMs = 0L
    @Volatile
    private var forceNextFrame = false
    @Volatile
    private var latestJpegBytes: ByteArray? = null
    @Volatile
    private var adaptiveQuality = 74
    @Volatile
    private var lastFrameSig: ByteArray? = null
    @Volatile
    private var lastSentFrameMs = 0L
    @Volatile
    private var framesSkipped = 0
    @Volatile
    private var frameSeq = 0L
    @Volatile
    private var totalActions = 0
    @Volatile
    private var failedActions = 0
    @Volatile
    private var projectionStarted = false
    @Volatile
    private var lastActivityMs = 0L
    @Volatile
    private var idleQuotaSaved = false

    private fun markActivity() {
        lastActivityMs = System.currentTimeMillis()
        idleQuotaSaved = false
    }

    private fun pcmRms(buf: ByteArray, length: Int): Double {
        val samples = length / 2
        if (samples <= 0) return 0.0
        var sumSq = 0.0
        var i = 0
        while (i + 1 < length) {
            val lo = buf[i].toInt() and 0xFF
            val hi = buf[i + 1].toInt()
            val s = (hi shl 8) or lo
            val sd = s.toDouble()
            sumSq += sd * sd
            i += 2
        }
        return kotlin.math.sqrt(sumSq / samples)
    }

    private fun isSensitivePackage(pkg: String): Boolean {
        val low = pkg.lowercase()
        return listOf(
            "bank", "paytm", "phonepe", "paisa", "gpay", "bhim", "paypal",
            "cred", "bitwarden", "1password", "keepass", "lastpass",
            "authenticator", "keyguard", "wallet", "binance", "coinbase"
        ).any { low.contains(it) }
    }

    private fun summarizeTool(name: String, args: JSONObject, sensitive: Boolean): String {
        if (sensitive) return "[redacted:sensitive]"
        return when (name) {
            "tap_target" -> args.optString("description", "").take(56)
            "tap_text" -> args.optString("query", "").take(56)
            "verify_action" -> args.optString("expectation", "").take(56)
            "type_text" -> "\"${args.optString("text", "").take(44)}\""
            "open_app" -> args.optString("appName", "").take(44)
            "open_url" -> args.optString("url", "").take(52)
            "navigate" -> "${args.optString("action", "")} ${args.optString("appName", "")}".trim().take(48)
            "system_control" -> "${args.optString("action", "")} ${args.optString("value", "")}".trim().take(48)
            "draw_touch", "draw_shape" -> args.optString("shape", "").take(40)
            "draw_text" -> args.optString("text", "").take(40)
            else -> ""
        }
    }

    private fun confirmationReason(name: String, args: JSONObject, sensitive: Boolean): String? {
        if (!confirmSensitive) return null
        if (sensitive && name in setOf("tap", "tap_text", "tap_target", "type_text", "gesture", "swipe_drag")) {
            return "Sensitive app action ($name)"
        }
        if (name == "navigate") {
            val act = args.optString("action", "").lowercase().trim()
            if (act in setOf("uninstall", "app_info")) {
                val app = args.optString("appName", "").trim()
                return "${act.replace('_', ' ')}: $app".take(64)
            }
        }
        if (name == "system_control") {
            val act = args.optString("action", "").lowercase().trim()
            if (act in setOf("wifi_settings", "bluetooth_settings", "display_settings")) {
                return "Open system setting: $act"
            }
        }
        return null
    }

    private fun consumeMatchingPending(name: String): Int? {
        val now = System.currentTimeMillis()
        synchronized(historyLock) {
            val match = pendingActions.values.firstOrNull { it.name == name && (now - it.createdAtMs) >= 500L }
            if (match != null) {
                pendingActions.remove(match.id)
                return match.id
            }
        }
        return null
    }

    private fun queuePendingAction(name: String, args: JSONObject, reason: String, sensitive: Boolean): JSONObject {
        val detail = if (sensitive) "[redacted:sensitive]" else reason
        val id = addHistory(name, "pending", detail, undoable = false)
        synchronized(historyLock) {
            pendingActions[id] = PendingAction(id, name, JSONObject(args.toString()), reason, sensitive, System.currentTimeMillis())
        }
        overlay?.showBubble("Confirm action?")
        return JSONObject()
            .put("blocked", "confirmation_required")
            .put("pendingId", id)
            .put("summary", detail)
            .put("sensitiveScreen", sensitive)
            .put(
                "hint",
                "Ask the user to confirm first. Only call again with confirmed=true AFTER the user agrees, or let them tap Approve in Task History."
            )
    }

    private fun performUndo(context: Context): JSONObject {
        val item = synchronized(historyLock) { undoStack.removeLastOrNull() }
        if (item != null) {
            return when (item) {
                is UndoItem.Volume -> {
                    val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, item.previous.coerceIn(0, max), AudioManager.FLAG_SHOW_UI)
                    JSONObject().put("status", "undone").put("action", "volume_restored").put("level", item.previous)
                }
                is UndoItem.Clipboard -> {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("Glider", item.previous))
                    JSONObject().put("status", "undone").put("action", "clipboard_restored")
                }
            }
        }
        val acc = GliderAccessibilityService.instance
        if (acc != null) {
            acc.pressBack()
            return JSONObject().put("status", "pressed_back")
        }
        return JSONObject().put("status", "nothing_to_undo")
    }

    private fun runPendingApproval(pendingId: Int) {
        val pending = synchronized(historyLock) { pendingActions.remove(pendingId) } ?: return
        val approvedArgs = JSONObject(pending.args.toString()).put("confirmed", true)
        val task = Runnable {
            val out = executeApprovedDirectly(pending.name, approvedArgs, pending.sensitive)
            val failed = out.has("error") || out.has("blocked") || (out.has("verified") && !out.optBoolean("verified", true))
            val detail = summarizeTool(pending.name, approvedArgs, pending.sensitive)
            updateHistory(pendingId, if (failed) "failed" else "completed", detail = detail)
            if (isRunning) {
                geminiClient?.sendTextMessage(
                    "User approved pending action #$pendingId (${pending.name}). Result: ${if (failed) "failed" else "completed"}."
                )
            } else {
                mainHandler.post { if (!isRunning) stopSelf() }
            }
        }
        val exec = actionExecutor
        if (exec != null && !exec.isShutdown) {
            exec.execute(task)
        } else {
            Thread(task, "GliderApprove-$pendingId").start()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopEverything()
                stopSelf()
            }
            ACTION_UNDO_LAST -> {
                val res = performUndo(this)
                val ok = !res.has("error") && res.optString("status") != "nothing_to_undo"
                if (res.optString("status") != "nothing_to_undo") {
                    addHistory("undo", if (ok) "completed" else "failed", res.optString("action", res.optString("status")))
                }
                showToast(
                    when (res.optString("status")) {
                        "undone" -> "Undid: ${res.optString("action")}"
                        "pressed_back" -> "Navigated back"
                        else -> "Nothing to undo"
                    }
                )
                if (!isRunning) stopSelf()
            }
            ACTION_APPROVE_PENDING -> {
                val pid = intent.getIntExtra(EXTRA_PENDING_ID, -1)
                if (pid > 0) runPendingApproval(pid)
                else if (!isRunning) stopSelf()
            }
            ACTION_DISMISS_PENDING -> {
                val pid = intent.getIntExtra(EXTRA_PENDING_ID, -1)
                val removed = synchronized(historyLock) { pendingActions.remove(pid) }
                if (removed != null) {
                    updateHistory(pid, "cancelled")
                    if (isRunning) {
                        geminiClient?.sendTextMessage("User cancelled pending action #$pid (${removed.name}).")
                    }
                }
                if (!isRunning) stopSelf()
            }
            ACTION_TOGGLE_MUTE -> {
                micMuted = !micMuted
                if (micMuted) {
                    geminiClient?.sendAudioStreamEnd()
                } else {
                    markActivity()
                }
                overlay?.showBubble(if (micMuted) "Mic muted" else "Listening")
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                if (isRunning) nm.notify(NOTIF_ID, buildNotification())
            }
            ACTION_SEND_TEXT -> {
                val text = intent.getStringExtra(EXTRA_TEXT_COMMAND)?.trim().orEmpty()
                if (text.isNotEmpty()) {
                    markActivity()
                    val local = OfflineCommandRouter.tryExecute(this, text)
                    if (local != null && local.handled) {
                        overlay?.showBubble(local.summary.take(24))
                    } else if (isRunning) {
                        geminiClient?.sendTextMessage(text)
                        overlay?.showBubble("Sent: ${text.take(22)}")
                    }
                }
            }
            ACTION_SWITCH_MODEL -> {
                ModelManager.ensureLoaded(this)
                val targetId = intent.getStringExtra(EXTRA_MODEL_ID)?.trim().orEmpty()
                if (targetId.isNotEmpty()) {
                    val (ok, msg) = ModelManager.setPrimary(this, ModelManager.Track.LIVE, targetId, "Manual selection")
                    if (!ok) {
                        showToast(msg)
                    } else if (isRunning) {
                        val (swOk, swMsg) = geminiClient?.switchModel(targetId, "Manual switch") ?: (false to "Not running")
                        if (!swOk) showToast(swMsg)
                        else overlay?.showBubble("Active: ${ModelManager.displayName(targetId).take(14)}")
                    }
                }
                if (!isRunning) stopSelf()
            }
            ACTION_START -> {
                ModelManager.ensureLoaded(this)
                AppMemoryStore.ensureLoaded(this)
                micMuted = false
                speakReplies = intent.getBooleanExtra(EXTRA_SPEAK_REPLIES, true)
                shareScreenImages = intent.getBooleanExtra(EXTRA_SHARE_SCREEN, true)
                teachingMode = intent.getBooleanExtra(EXTRA_TEACHING_MODE, false)
                confirmSensitive = intent.getBooleanExtra(EXTRA_CONFIRM_SENSITIVE, true)
                speedMode = intent.getStringExtra(EXTRA_SPEED_MODE) ?: "balanced"
                screenQuality = intent.getStringExtra(EXTRA_SCREEN_QUALITY) ?: "auto"
                customInstructions = intent.getStringExtra(EXTRA_CUSTOM_INSTRUCTIONS) ?: ""
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }
                if (resultCode == Activity.RESULT_OK && resultData != null) {
                    startEverything(resultCode, resultData)
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun cursorDurationMs(): Long = when (speedMode.lowercase()) {
        "fast" -> 90L
        "deliberate" -> 420L
        else -> 180L
    }

    private fun defaultSwipeMs(): Long = when (speedMode.lowercase()) {
        "fast" -> 170L
        "deliberate" -> 540L
        else -> 310L
    }

    private fun settleMs(action: String): Long {
        val base = when (speedMode.lowercase()) {
            "fast" -> 160L
            "deliberate" -> 600L
            else -> 280L
        }
        return when (action) {
            "open_app", "open_url", "uninstall" -> maxOf(320L, base + 120L)
            "type_text", "tap_text", "tap_target", "tap" -> base
            else -> maxOf(140L, base - 80L)
        }
    }

    private fun startEverything(resultCode: Int, resultData: Intent) {
        isRunning = true
        createNotificationChannel()
        startForeground(NOTIF_ID, buildNotification())

        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val densityDpi: Int
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            screenW = bounds.width()
            screenH = bounds.height()
            densityDpi = resources.configuration.densityDpi
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(metrics)
            screenW = metrics.widthPixels
            screenH = metrics.heightPixels
            densityDpi = metrics.densityDpi
        }

        overlay = GliderOverlayManager(this) {
            stopEverything()
            stopSelf()
        }.apply {
            cursorDurationMs = this@GliderAgentService.cursorDurationMs()
            show()
        }

        initAudioTrack24k()
        actionExecutor = Executors.newSingleThreadExecutor()

        val apiKey = ApiKeyStore.resolve(this)
        if (apiKey.isBlank()) {
            showToast("Missing Gemini API key. Open Glider to add one.")
            stopEverything()
            stopSelf()
            return
        }

        sketchClient = GeminiPlannerClient(apiKey)

        geminiClient = GeminiLiveClient(
            apiKey = apiKey,
            teachingMode = teachingMode,
            speedMode = speedMode,
            customInstructions = customInstructions,
            confirmSensitive = confirmSensitive,
            listener = object : GeminiLiveClient.Listener {
                override fun onSocketOpen(usingModel: String) {
                    if (!isRunning) return
                    overlay?.showBubble("Setting up...")
                }

                override fun onReady(usingModel: String) {
                    if (!isRunning) return
                    markActivity()
                    Log.d(TAG, "Ready with model=$usingModel")
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.notify(NOTIF_ID, buildNotification())
                    overlay?.showBubble(if (teachingMode) "Teaching Mode" else "Listening")
                    if (!projectionStarted) {
                        projectionStarted = true
                        if (shareScreenImages) {
                            try {
                                startScreenProjection(resultCode, resultData, densityDpi)
                            } catch (e: Exception) {
                                showToast("Screen capture failed: ${e.message ?: "unknown error"}")
                            }
                        }
                        try {
                            startMicCapture16k()
                        } catch (e: Exception) {
                            showToast("Mic failed: ${e.message ?: "unknown error"}")
                            stopEverything()
                            stopSelf()
                        }
                    } else {
                        forceNextFrame = true
                    }
                }

                override fun onModelSwitched(activeModelName: String, reason: String) {
                    if (!isRunning) return
                    overlay?.showBubble("Model: ${activeModelName.take(16)}")
                    showToast("Switched to $activeModelName — $reason")
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.notify(NOTIF_ID, buildNotification())
                }

                override fun onReconnecting(attempt: Int, maxAttempts: Int) {
                    if (!isRunning) return
                    overlay?.showBubble("Reconnecting $attempt/$maxAttempts")
                }

                override fun onMetrics(connectMs: Long, responseMs: Long) {
                    Log.d(TAG, "Metrics: ws=${connectMs}ms resp=${responseMs}ms")
                }

                override fun onInteractionStatus(status: String) {
                    if (!isRunning) return
                    when {
                        status.endsWith("IN_PROGRESS") -> {
                            markActivity()
                            overlay?.showBubble("Thinking...")
                        }
                        status.endsWith("IDLE") -> overlay?.showBubble(if (teachingMode) "Teaching Mode" else "Listening")
                    }
                }

                override fun onAudioChunk(pcm24k: ByteArray) {
                    markActivity()
                    if (speakReplies) {
                        audioTrack?.write(pcm24k, 0, pcm24k.size)
                    }
                }

                override fun onInterrupted() {
                    audioTrack?.pause()
                    audioTrack?.flush()
                    audioTrack?.play()
                }

                override fun onToolCall(id: String, name: String, args: JSONObject) {
                    val exec = actionExecutor
                    if (exec != null && !exec.isShutdown) {
                        exec.execute { executeTool(id, name, args) }
                    } else {
                        executeTool(id, name, args)
                    }
                }

                override fun onError(message: String) {
                    Log.e(TAG, "Live error: $message")
                    overlay?.showBubble(message.take(36))
                    showToast(message)
                }

                override fun onClosed() {
                    stopEverything()
                    stopSelf()
                }
            }
        ).also { it.connect() }
    }

    private fun showToast(message: String) {
        mainHandler.post {
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        }
    }

    private fun normToPxX(v: Double): Float = (v.coerceIn(0.0, 1000.0) / 1000.0 * screenW).toFloat()
    private fun normToPxY(v: Double): Float = (v.coerceIn(0.0, 1000.0) / 1000.0 * screenH).toFloat()

    private fun parsePoints(arr: JSONArray?): List<PointF> {
        if (arr == null) return emptyList()
        val list = ArrayList<PointF>(arr.length())
        for (i in 0 until arr.length()) {
            val pt = arr.optJSONObject(i) ?: continue
            list.add(PointF(normToPxX(pt.optDouble("x", 500.0)), normToPxY(pt.optDouble("y", 500.0))))
        }
        return list
    }

    private fun attachFreshScreen(
        acc: GliderAccessibilityService,
        response: JSONObject,
        action: String,
        prevPkg: String = "",
    ) {
        forceNextFrame = true
        val waitMs = settleMs(action)
        if (action in setOf("open_app", "open_url", "uninstall") && prevPkg.isNotEmpty()) {
            val deadline = System.currentTimeMillis() + 1100L
            try { Thread.sleep(minOf(240L, waitMs)) } catch (_: InterruptedException) {}
            while (System.currentTimeMillis() < deadline && acc.getCurrentPackage() == prevPkg) {
                try { Thread.sleep(110L) } catch (_: InterruptedException) { break }
            }
        } else {
            try { Thread.sleep(waitMs) } catch (_: InterruptedException) {}
        }
        response.put("screen", acc.getScreenTree(screenW, screenH, maxNodes = 65))
    }

    private fun sigChanged(before: ByteArray?): Boolean? {
        if (before == null) return null
        val after = lastFrameSig ?: return null
        if (before.size != after.size || before.isEmpty()) return null
        var diffSum = 0
        for (k in before.indices) {
            diffSum += kotlin.math.abs((after[k].toInt() and 0xFF) - (before[k].toInt() and 0xFF))
        }
        return (diffSum / before.size) >= 2
    }

    private fun pushUndoSnapshot(action: String) {
        try {
            when (action) {
                "volume_set", "volume_up", "volume_down", "volume_mute" -> {
                    val audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                    val cur = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                    synchronized(historyLock) {
                        undoStack.addLast(UndoItem.Volume(cur))
                        while (undoStack.size > 15) undoStack.removeFirst()
                    }
                }
                "clipboard_set" -> {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val prev = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
                    synchronized(historyLock) {
                        undoStack.addLast(UndoItem.Clipboard(prev))
                        while (undoStack.size > 15) undoStack.removeFirst()
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun executeTool(callId: String, name: String, args: JSONObject) {
        val activePkg = GliderAccessibilityService.instance?.getCurrentPackage().orEmpty()
        val sensitive = activePkg.isNotEmpty() && isSensitivePackage(activePkg)
        val confirmReason = confirmationReason(name, args, sensitive)
        var matchedPendingId: Int? = null
        var gated = false
        if (confirmReason != null) {
            if (args.optBoolean("confirmed", false)) {
                matchedPendingId = consumeMatchingPending(name)
                if (matchedPendingId == null) gated = true
            } else {
                gated = true
            }
        }

        if (gated && confirmReason != null) {
            totalActions++
            val pendingResp = queuePendingAction(name, args, confirmReason, sensitive)
            geminiClient?.sendToolResponse(callId, name, pendingResp)
            return
        }

        geminiClient?.setToolBusy(true)
        val response = try {
            executeApprovedDirectly(name, args, sensitive)
        } finally {
            geminiClient?.setToolBusy(false)
        }

        totalActions++
        val failed = response.has("error") || response.has("blocked") || (response.has("verified") && !response.optBoolean("verified", true))
        if (failed) failedActions++
        var detail = summarizeTool(name, args, sensitive)
        if (!sensitive) {
            val obs = response.optString("observed", "").trim()
            if (obs.isNotEmpty()) {
                detail = if (detail.isNotEmpty()) "$detail — $obs" else obs
            } else if (response.has("screenChanged") && name in setOf("tap_target", "tap", "type_text", "draw_touch", "draw_text")) {
                detail = "$detail (${if (response.optBoolean("screenChanged")) "changed" else "no change"})".trim()
            }
        }
        val undoable = name == "system_control" &&
            args.optString("action", "").lowercase().trim() in setOf("volume_set", "volume_up", "volume_down", "volume_mute", "clipboard_set") &&
            !failed
        val statusStr = if (failed) "failed" else "completed"
        if (matchedPendingId != null) {
            updateHistory(matchedPendingId, statusStr, detail = detail, undoable = undoable)
        } else {
            addHistory(name, statusStr, detail, undoable = undoable)
        }
        if (!sensitive) {
            geminiClient?.recordContext("$name(${detail.take(40)}) -> $statusStr")
        }
        geminiClient?.sendToolResponse(callId, name, response)
    }

    private fun executeApprovedDirectly(name: String, args: JSONObject, sensitive: Boolean = false): JSONObject {
        val response = JSONObject()

        // Non-blocking overlay drawing, system plugins, and visual verification work without Accessibility.
        when (name) {
            "draw_shape" -> {
                val ok = handleDrawShape(args)
                return response.put("status", if (ok) "drawn" else "invalid_shape")
            }
            "clear_drawings" -> {
                overlay?.clearDrawings()
                overlay?.showBubble("Cleared")
                return response.put("status", "cleared")
            }
            "restyle_drawings" -> {
                val rawColor = args.optString("color", "#0088FF")
                val parsed = GliderDrawOverlayView.parseColorOrDefault(rawColor)
                overlay?.restyleDrawings(parsed)
                overlay?.showBubble("Color: ${rawColor.take(12)}")
                return response.put("status", "restyled")
            }
            "verify_action" -> {
                val expectation = args.optString("expectation", "").trim()
                if (expectation.isEmpty()) return response.put("error", "empty_expectation")
                if (sensitive) return response.put("error", "redacted_sensitive_window").put("sensitiveScreen", true)
                val frame = latestJpegBytes
                val client = sketchClient
                if (frame == null || client == null) {
                    return response.put("error", "no_screen_frame")
                }
                overlay?.showBubble("Verifying...")
                val (verified, observed, err) = client.verifyScreen(frame, expectation)
                AppMemoryStore.recordLesson(
                    this,
                    GliderAccessibilityService.instance?.getCurrentPackage().orEmpty().ifEmpty { "android" },
                    "verify_action",
                    verified,
                    "${expectation.take(48)} -> ${observed.take(68)}",
                    sensitive = false,
                )
                return response
                    .put("status", if (verified) "verified" else "not_verified")
                    .put("verified", verified)
                    .put("expectation", expectation)
                    .put("observed", observed)
                    .apply { if (err != null && observed.startsWith("verification_unavailable")) put("error", err) }
            }
            "system_control" -> {
                val act = args.optString("action", "").lowercase().trim()
                val value = args.optString("value", "")
                val out = when (act) {
                    "app_cards" -> {
                        val obj = JSONObject()
                        AppMemoryStore.listCards(this).forEach { (k, v) -> obj.put(k, v) }
                        JSONObject().put("status", "ok").put("cards", obj)
                    }
                    "recent_lessons" -> {
                        val arr = org.json.JSONArray()
                        AppMemoryStore.recentLessons(this, 8).forEach { arr.put(it) }
                        JSONObject().put("status", "ok").put("lessons", arr)
                    }
                    "remember_rule" -> {
                        val idx = value.indexOf(':')
                        if (idx <= 0) JSONObject().put("error", "use format 'app:concise rule'")
                        else {
                            val ak = value.substring(0, idx).trim()
                            val rv = value.substring(idx + 1).trim()
                            val ok = AppMemoryStore.saveCard(this, ak, rv)
                            JSONObject().put("status", if (ok) "saved" else "invalid_rule").put("app", ak.lowercase())
                        }
                    }
                    "history" -> {
                        val (connMs, respMs) = geminiClient?.lastMetrics() ?: (0L to 0L)
                        val pendingCount = getTaskHistory().count { it.status == "pending" }
                        JSONObject()
                            .put("status", "ok")
                            .put("total", totalActions)
                            .put("failed", failedActions)
                            .put("pending", pendingCount)
                            .put("undoAvailable", undoCount())
                            .put("framesSkipped", framesSkipped)
                            .put("connectMs", connMs)
                            .put("responseMs", respMs)
                            .put("recent", historyAsJsonArray())
                    }
                    "undo" -> performUndo(this)
                    else -> {
                        pushUndoSnapshot(act)
                        GliderSystemPlugin.handleAction(this, act, value)
                    }
                }
                overlay?.showBubble("Plugin: ${act.take(14)}")
                return out
            }
        }

        val acc = GliderAccessibilityService.instance
            ?: return response.put("error", "accessibility_disabled")

        if (teachingMode && name !in setOf("read_screen")) {
            return response
                .put("blocked", "teaching_mode")
                .put("hint", "Teaching Mode is ON. Use draw_shape to circle/arrow the target button and explain.")
        }

        try {
            when (name) {
                "read_screen" -> {
                    forceNextFrame = true
                    response.put("status", "ok").put("screen", acc.getScreenTree(screenW, screenH, maxNodes = 80))
                }
                "tap" -> {
                    val beforeTree = acc.getScreenTree(screenW, screenH, maxNodes = 35)
                    val px = normToPxX(args.optDouble("x", 500.0))
                    val py = normToPxY(args.optDouble("y", 500.0))
                    overlay?.moveCursor(px.toInt(), py.toInt(), args.optString("label", "Tap"))
                    val ok = acc.tap(px, py)
                    response.put("status", if (ok) "ok" else "gesture_failed")
                    attachFreshScreen(acc, response, name)
                    response.put("screenChanged", response.optString("screen", "") != beforeTree)
                }
                "tap_text" -> {
                    val beforeTree = acc.getScreenTree(screenW, screenH, maxNodes = 35)
                    val q = args.optString("query", "")
                    overlay?.showBubble("Tap: ${q.take(22)}")
                    val res = acc.clickByText(q)
                    response.put("result", res)
                    attachFreshScreen(acc, response, name)
                    response.put("screenChanged", response.optString("screen", "") != beforeTree)
                }
                "tap_target" -> {
                    val beforeTree = acc.getScreenTree(screenW, screenH, maxNodes = 35)
                    val desc = args.optString("description", "").trim()
                    overlay?.showBubble("Find: ${desc.take(18)}")
                    // 1) Instant 0ms Android Accessibility UI tree match first (exact pixels, zero API lag!)
                    val quick = acc.clickByText(desc)
                    if (quick.startsWith("clicked:") || quick.startsWith("tapped:")) {
                        response.put("status", "ok").put("via", "accessibility").put("result", quick)
                        attachFreshScreen(acc, response, name)
                        response.put("screenChanged", response.optString("screen", "") != beforeTree)
                    } else {
                        // 2) Fast single-pass vision fallback (thinkingBudget=0) for unlabeled icons
                        val frame = latestJpegBytes
                        val (hit, err) = if (frame != null && sketchClient != null) {
                            sketchClient!!.locateTarget(frame, screenW, screenH, desc)
                        } else {
                            null to "no_screen_frame"
                        }
                        if (hit == null) {
                            response.put("error", err ?: "target_not_found")
                        } else {
                            overlay?.moveCursor(hit.px.toInt(), hit.py.toInt(), hit.label)
                            val ok = acc.tap(hit.px, hit.py)
                            response.put("status", if (ok) "ok" else "gesture_failed")
                                .put("via", "vision")
                                .put("target", hit.label)
                            attachFreshScreen(acc, response, name)
                            response.put("screenChanged", response.optString("screen", "") != beforeTree)
                        }
                    }
                }
                "type_text" -> {
                    val beforeTree = acc.getScreenTree(screenW, screenH, maxNodes = 35)
                    val sigBefore = lastFrameSig?.copyOf()
                    val txt = args.optString("text", "")
                    val target = args.optString("targetQuery", "")
                    val submit = args.optBoolean("submit", false)
                    overlay?.showBubble(txt.take(24))
                    val res = acc.typeInto(txt, target, submit)
                    response.put("result", res)
                    attachFreshScreen(acc, response, name)
                    val treeChanged = response.optString("screen", "") != beforeTree
                    val visChanged = sigChanged(sigBefore) == true
                    response.put("screenChanged", treeChanged || visChanged)
                }
                "scroll" -> {
                    val dir = args.optString("direction", "down")
                    overlay?.showBubble("Scroll $dir")
                    val ok = acc.scroll(dir, screenW, screenH)
                    response.put("status", if (ok) "ok" else "gesture_failed")
                    attachFreshScreen(acc, response, name)
                }
                "swipe_drag" -> {
                    val x1 = normToPxX(args.optDouble("x1", 500.0))
                    val y1 = normToPxY(args.optDouble("y1", 700.0))
                    val x2 = normToPxX(args.optDouble("x2", 500.0))
                    val y2 = normToPxY(args.optDouble("y2", 300.0))
                    val dur = args.optLong("durationMs", defaultSwipeMs())
                    overlay?.moveCursor(x2.toInt(), y2.toInt(), "Swiping")
                    val ok = acc.swipeDrag(x1, y1, x2, y2, dur)
                    response.put("status", if (ok) "ok" else "gesture_failed")
                    attachFreshScreen(acc, response, name)
                }
                "gesture" -> {
                    val kind = args.optString("type", "double_tap").lowercase().trim()
                    val px = normToPxX(args.optDouble("x", 500.0))
                    val py = normToPxY(args.optDouble("y", 500.0))
                    overlay?.moveCursor(px.toInt(), py.toInt(), if (kind == "long_press") "Hold" else "Double tap")
                    val ok = if (kind == "long_press") {
                        acc.longPress(px, py, args.optLong("durationMs", 700L))
                    } else {
                        acc.doubleTap(px, py)
                    }
                    response.put("status", if (ok) "ok" else "gesture_failed")
                    attachFreshScreen(acc, response, name)
                }
                "open_app" -> {
                    val appName = args.optString("appName", "")
                    val prevPkg = acc.getCurrentPackage()
                    overlay?.showBubble("Open ${appName.take(20)}")
                    val ok = acc.openApp(appName)
                    response.put("status", if (ok) "opened" else "app_not_found")
                    if (ok) attachFreshScreen(acc, response, name, prevPkg)
                }
                "open_url" -> {
                    val url = args.optString("url", "")
                    val prevPkg = acc.getCurrentPackage()
                    overlay?.showBubble("Opening link")
                    val ok = acc.openUrl(url)
                    response.put("status", if (ok) "opened" else "invalid_url")
                    if (ok) attachFreshScreen(acc, response, name, prevPkg)
                }
                "navigate" -> {
                    val action = args.optString("action", "").lowercase().trim()
                    val appName = args.optString("appName", "")
                    when (action) {
                        "home" -> { overlay?.showBubble("Home"); acc.pressHome(); response.put("status", "ok"); attachFreshScreen(acc, response, action) }
                        "back" -> { overlay?.showBubble("Back"); acc.pressBack(); response.put("status", "ok"); attachFreshScreen(acc, response, action) }
                        "recents" -> { overlay?.showBubble("Recents"); acc.openRecents(); response.put("status", "ok"); attachFreshScreen(acc, response, action) }
                        "notifications" -> { overlay?.showBubble("Notifications"); acc.openNotifications(); response.put("status", "ok"); attachFreshScreen(acc, response, action) }
                        "quick_settings" -> { overlay?.showBubble("Quick Settings"); acc.openQuickSettings(); response.put("status", "ok"); attachFreshScreen(acc, response, action) }
                        "list_apps" -> {
                            val arr = JSONArray()
                            acc.listInstalledApps().forEach { arr.put(it) }
                            response.put("status", "ok").put("apps", arr)
                        }
                        "app_info" -> {
                            overlay?.showBubble("App info")
                            val ok = acc.openAppInfo(appName)
                            response.put("status", if (ok) "opened" else "app_not_found")
                            if (ok) attachFreshScreen(acc, response, action)
                        }
                        "uninstall" -> {
                            val prevPkg = acc.getCurrentPackage()
                            overlay?.showBubble("Uninstall ${appName.take(18)}")
                            val res = acc.uninstallApp(appName)
                            response.put("result", res)
                            if (res.startsWith("uninstall_dialog_opened:")) {
                                attachFreshScreen(acc, response, action, prevPkg)
                            }
                        }
                        else -> response.put("error", "unknown_nav_action:$action")
                    }
                }
                "draw_touch" -> {
                    val seqBefore = frameSeq
                    val sigBefore = lastFrameSig?.copyOf()
                    val beforeJpeg = latestJpegBytes
                    handleDrawTouch(acc, args, response)
                    forceNextFrame = true
                    val afterJpeg = waitForFreshFrame(seqBefore, 650L)
                    sigChanged(sigBefore)?.let { response.put("screenChanged", it) }
                    if (beforeJpeg != null && afterJpeg != null && afterJpeg !== beforeJpeg) {
                        val diffPct = GeminiPlannerClient.captureDiffPercent(beforeJpeg, afterJpeg)
                        response.put("diffPct", diffPct)
                        if (diffPct >= 0.8) response.put("screenChanged", true)
                    }
                    if (!sensitive && args.optBoolean("critique", false) && afterJpeg != null) {
                        val subj = args.optString("shape", "").trim().ifEmpty { "vector SVG artwork" }
                        sketchClient?.critiqueDrawing(afterJpeg, subj)?.let { cr ->
                            response.put("looksGood", cr.looksGood)
                                .put("critiqueScore", cr.score)
                                .put("critique", cr.critique)
                                .put("fixHint", cr.fixHint)
                            AppMemoryStore.recordLesson(
                                this,
                                acc.getCurrentPackage().ifEmpty { "android" },
                                "draw_critique",
                                cr.looksGood,
                                "${subj.take(36)} (${cr.score}/10): ${cr.critique.take(60)}",
                                sensitive = false,
                            )
                        }
                    }
                }
                "draw_text" -> {
                    val seqBefore = frameSeq
                    val sigBefore = lastFrameSig?.copyOf()
                    val beforeJpeg = latestJpegBytes
                    handleDrawText(acc, args, response)
                    forceNextFrame = true
                    val afterJpeg = waitForFreshFrame(seqBefore, 650L)
                    sigChanged(sigBefore)?.let { response.put("screenChanged", it) }
                    if (beforeJpeg != null && afterJpeg != null && afterJpeg !== beforeJpeg) {
                        val diffPct = GeminiPlannerClient.captureDiffPercent(beforeJpeg, afterJpeg)
                        response.put("diffPct", diffPct)
                        if (diffPct >= 0.8) response.put("screenChanged", true)
                    }
                }
                else -> response.put("error", "unknown_tool:$name")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Tool $name failed", e)
            response.put("error", e.message ?: "action_failed")
        }

        if (sensitive || isSensitivePackage(acc.getCurrentPackage())) {
            response.put("sensitiveScreen", true)
        }
        return response
    }

    private fun handleDrawText(acc: GliderAccessibilityService, args: JSONObject, response: JSONObject) {
        val text = args.optString("text", "").trim()
        if (text.isEmpty()) {
            response.put("error", "empty_text")
            return
        }
        val cx = normToPxX(args.optDouble("x", 500.0))
        val cy = normToPxY(args.optDouble("y", 500.0))
        val defaultSize = (screenW.toFloat() / maxOf(3f, text.length * 1.15f)).coerceIn(36f, 100f)
        val size = args.optDouble("size", defaultSize.toDouble()).toFloat()
        val strokes = GliderDrawingPlugin.textToStrokes(text, cx, cy, size)
        if (strokes.isEmpty()) {
            response.put("error", "no_drawable_glyphs")
            return
        }
        overlay?.showBubble("Writing: ${text.take(16)}")
        val totalDur = (strokes.size * 220L).coerceIn(1000L, 6000L)
        val done = acc.drawMultiStroke(strokes, totalDur, gapMs = 60L) { px, py ->
            overlay?.moveCursor(px.toInt(), py.toInt(), "Writing...")
        }
        response.put("status", "written").put("text", text).put("strokesCompleted", done)
    }

    private fun handleDrawTouch(acc: GliderAccessibilityService, args: JSONObject, response: JSONObject) {
        val rawShape = args.optString("shape", "").trim()
        val rawSvg = args.optString("svg", "").trim()
        val rawPoints = parsePoints(args.optJSONArray("points"))

        if (rawSvg.isNotEmpty()) {
            val cx = normToPxX(args.optDouble("x", 500.0))
            val cy = normToPxY(args.optDouble("y", 500.0))
            val minDim = minOf(screenW, screenH).toFloat()
            val r = (args.optDouble("radius", 280.0).coerceIn(40.0, 460.0) / 1000.0 * minDim).toFloat()
            val parsed = SvgDrawingHelper.svgToStrokes(rawSvg, 500f, 500f, 400f, 400f)
            if (parsed.error != null || parsed.strokes.isEmpty()) {
                response.put("error", "invalid_svg:${parsed.error ?: "empty"}")
                return
            }
            val mappedStrokes = parsed.strokes.map { st ->
                st.map { pt ->
                    android.graphics.PointF(
                        (cx + ((pt.x - 500f) / 400f) * r).coerceIn(8f, screenW - 8f),
                        (cy + ((pt.y - 500f) / 400f) * r).coerceIn(8f, screenH - 8f),
                    )
                }
            }
            overlay?.showBubble("Drawing SVG...")
            val totalDur = (mappedStrokes.size * 240L).coerceIn(1000L, 6500L)
            val done = acc.drawMultiStroke(mappedStrokes, totalDur, gapMs = 55L) { px, py ->
                overlay?.moveCursor(px.toInt(), py.toInt(), "Drawing...")
            }
            response.put("status", "drawn").put("source", "sanitized_svg").put("strokesCompleted", done)
            if (parsed.removedItems.isNotEmpty()) {
                val arr = org.json.JSONArray()
                parsed.removedItems.take(8).forEach { arr.put(it) }
                response.put("svgSanitizedRemoved", arr)
            }
            return
        }

        if (rawShape.isEmpty() && rawPoints.size >= 2) {
            val smoothed = GliderDrawingPlugin.smoothStroke(rawPoints, samplesPerSeg = 3)
            overlay?.moveCursor(smoothed.last().x.toInt(), smoothed.last().y.toInt(), "Drawing")
            val ok = acc.drawGesture(smoothed.map { it.x to it.y }, 950L)
            response.put("status", if (ok) "drawn_path" else "gesture_failed")
            return
        }

        val cx = normToPxX(args.optDouble("x", 500.0))
        val cy = normToPxY(args.optDouble("y", 500.0))
        val minDim = minOf(screenW, screenH).toFloat()
        val r = (args.optDouble("radius", 240.0).coerceIn(30.0, 460.0) / 1000.0 * minDim).toFloat()

        val lower = rawShape.lowercase()
        val builtInMatch = listOf(
            "scenery", "landscape", "mountain", "house", "home", "tree", "car", "cat",
            "fish", "stickman", "person", "rocket", "butterfly", "umbrella", "cloud",
            "moon", "crescent", "smiley", "smile", "face", "sun", "flower", "heart",
            "star", "spiral", "wave", "zigzag", "circle", "oval", "ellipse", "triangle",
            "square", "rect", "rectangle", "diamond", "pentagon", "hexagon", "checkmark",
            "tick", "cross", "plus", "arrow", "line"
        ).firstOrNull { lower == it || (lower.split(" ").size <= 2 && lower.contains(it)) }

        overlay?.showBubble("Drawing ${rawShape.take(18)}")

        val strokes: List<List<PointF>>
        val source: String
        if (GliderDrawingPlugin.hasExtra(lower)) {
            strokes = GliderDrawingPlugin.generateExtra(lower, cx, cy, r, r)
            source = "plugin:$lower"
        } else if (builtInMatch != null && GliderShapeMath.hasBuiltIn(builtInMatch)) {
            strokes = GliderShapeMath.generateStrokes(builtInMatch, cx, cy, r, r)
            source = "template:$builtInMatch"
        } else {
            val (planned, err) = sketchClient?.generateComplexDrawingStrokes(rawShape, cx, cy, r, r)
                ?: (emptyList<List<PointF>>() to "sketch_unavailable")
            if (planned.isEmpty()) {
                response.put("error", err ?: "could_not_plan_drawing")
                return
            }
            strokes = planned
            source = "ai_vector_smoothed"
        }

        val totalDur = (strokes.size * 340L).coerceIn(1200L, 6000L)
        val done = acc.drawMultiStroke(strokes, totalDur, gapMs = 75L) { px, py ->
            overlay?.moveCursor(px.toInt(), py.toInt(), "Drawing...")
        }
        response.put("status", "drawn").put("source", source).put("strokesCompleted", done)
    }

    private fun handleDrawShape(args: JSONObject): Boolean {
        val kind = args.optString("shape", "").lowercase().trim()
        val color = GliderDrawOverlayView.parseColorOrDefault(args.optString("color", ""))
        val strokeWidth = args.optDouble("strokeWidth", 10.0).toFloat().coerceIn(2f, 40f)
        val label = args.optString("label", "").takeIf { it.isNotBlank() }

        val minDim = minOf(screenW, screenH).toFloat()
        val shapeObj: GliderDrawOverlayView.Shape? = when (kind) {
            "circle" -> {
                val cx = normToPxX(args.optDouble("x", 500.0))
                val cy = normToPxY(args.optDouble("y", 500.0))
                val r = (args.optDouble("radius", 80.0).coerceIn(10.0, 480.0) / 1000.0 * minDim).toFloat()
                GliderDrawOverlayView.Shape.Circle(cx, cy, r, color, strokeWidth, label)
            }
            "oval", "ellipse" -> {
                val cx = normToPxX(args.optDouble("x", 500.0))
                val cy = normToPxY(args.optDouble("y", 500.0))
                val baseR = args.optDouble("radius", 90.0).coerceIn(10.0, 480.0)
                val rx = (baseR * 1.25 / 1000.0 * minDim).toFloat()
                val ry = (baseR * 0.85 / 1000.0 * minDim).toFloat()
                GliderDrawOverlayView.Shape.Oval(cx, cy, rx, ry, color, strokeWidth, label)
            }
            "rect", "box", "rectangle" -> {
                val l = normToPxX(args.optDouble("x1", 200.0))
                val t = normToPxY(args.optDouble("y1", 300.0))
                val r = normToPxX(args.optDouble("x2", 800.0))
                val b = normToPxY(args.optDouble("y2", 600.0))
                GliderDrawOverlayView.Shape.Rect(minOf(l, r), minOf(t, b), maxOf(l, r), maxOf(t, b), color, strokeWidth, label)
            }
            "arrow" -> {
                val x1 = normToPxX(args.optDouble("x1", 250.0))
                val y1 = normToPxY(args.optDouble("y1", 500.0))
                val x2 = normToPxX(args.optDouble("x2", 750.0))
                val y2 = normToPxY(args.optDouble("y2", 500.0))
                GliderDrawOverlayView.Shape.Arrow(x1, y1, x2, y2, color, strokeWidth, label)
            }
            "text", "label", "callout" -> {
                val tx = normToPxX(args.optDouble("x", 500.0))
                val ty = normToPxY(args.optDouble("y", 350.0))
                val text = label ?: return false
                GliderDrawOverlayView.Shape.Callout(tx, ty, color, strokeWidth, text)
            }
            else -> {
                val cx = normToPxX(args.optDouble("x", 500.0))
                val cy = normToPxY(args.optDouble("y", 500.0))
                val r = (args.optDouble("radius", 140.0).coerceIn(20.0, 460.0) / 1000.0 * minDim).toFloat()
                val strokes = if (GliderDrawingPlugin.hasExtra(kind)) {
                    GliderDrawingPlugin.generateExtra(kind, cx, cy, r, r)
                } else {
                    GliderShapeMath.generateStrokes(kind, cx, cy, r, r)
                }
                GliderDrawOverlayView.Shape.MultiStroke(strokes, cx - r, cy - r - 16f, color, strokeWidth, label)
            }
        }

        if (shapeObj != null) {
            overlay?.drawShape(shapeObj)
            label?.let { overlay?.showBubble(it.take(28)) }
            return true
        }
        return false
    }

    private fun startScreenProjection(resultCode: Int, data: Intent, densityDpi: Int) {
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = mpm.getMediaProjection(resultCode, data) ?: return
        mediaProjection = projection

        // Full adaptive capture (RAM-only; adapts JPEG quality 56..86 to OkHttp queue backpressure).
        val scaledW = when (screenQuality.lowercase()) {
            "native" -> screenW.coerceIn(720, 1440)
            "720" -> 720
            else -> screenW.coerceIn(720, 1080)
        }
        val scaledH = (scaledW.toFloat() * screenH / screenW).toInt().coerceAtLeast(1)
        val reader = ImageReader.newInstance(scaledW, scaledH, PixelFormat.RGBA_8888, 2)
        imageReader = reader

        val thread = HandlerThread("GliderCapture").also { it.start() }
        captureThread = thread
        val handler = Handler(thread.looper)

        reader.setOnImageAvailableListener({ r ->
            val now = System.currentTimeMillis()
            val image = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                val queued = geminiClient?.queueSizeBytes() ?: 0L
                // Adapt JPEG quality and frame interval cleanly to mobile network speed.
                when {
                    queued > 96_000L -> {
                        adaptiveQuality = 56
                        return@setOnImageAvailableListener // skip stale frame while network catches up
                    }
                    queued > 32_000L -> adaptiveQuality = 64
                    queued < 8_000L -> adaptiveQuality = minOf(86, adaptiveQuality + 2)
                }
                val baseGap = when {
                    adaptiveQuality <= 60 -> 1350L
                    adaptiveQuality <= 70 -> 1050L
                    else -> 880L
                }
                val activePkg = GliderAccessibilityService.instance?.getCurrentPackage().orEmpty()
                if (activePkg.isNotEmpty() && isSensitivePackage(activePkg)) {
                    framesSkipped++
                    return@setOnImageAvailableListener
                }
                val minGap = when {
                    forceNextFrame -> 190L
                    idleQuotaSaved -> 5000L
                    else -> baseGap
                }
                if (now - lastFrameMs < minGap) return@setOnImageAvailableListener
                val plane = image.planes[0]
                val buffer = plane.buffer
                val pixelStride = plane.pixelStride
                if (pixelStride <= 0) return@setOnImageAvailableListener
                val rowStride = plane.rowStride
                val rowPadding = maxOf(0, rowStride - pixelStride * scaledW)
                val wasForced = forceNextFrame
                lastFrameMs = now
                forceNextFrame = false
                buffer.rewind()
                val bitmap = Bitmap.createBitmap(
                    scaledW + rowPadding / pixelStride,
                    scaledH,
                    Bitmap.Config.ARGB_8888
                )
                bitmap.copyPixelsFromBuffer(buffer)
                val cropped = Bitmap.createBitmap(bitmap, 0, 0, scaledW, scaledH)

                // Fast 64-byte luminance signature to skip redundant JPEG encoding & uploads
                val sig = ByteArray(64)
                var idx = 0
                for (gy in 0 until 8) {
                    val py = ((gy + 0.5f) * scaledH / 8f).toInt().coerceIn(0, scaledH - 1)
                    for (gx in 0 until 8) {
                        val px = ((gx + 0.5f) * scaledW / 8f).toInt().coerceIn(0, scaledW - 1)
                        val c = cropped.getPixel(px, py)
                        val lum = (((c shr 16) and 0xFF) * 3 + ((c shr 8) and 0xFF) * 6 + (c and 0xFF)) / 10
                        sig[idx++] = lum.toByte()
                    }
                }
                val prev = lastFrameSig
                if (!wasForced && prev != null && (now - lastSentFrameMs) < 4500L) {
                    var diffSum = 0
                    for (k in 0 until 64) {
                        diffSum += kotlin.math.abs((sig[k].toInt() and 0xFF) - (prev[k].toInt() and 0xFF))
                    }
                    if (diffSum / 64 < 3) {
                        framesSkipped++
                        cropped.recycle()
                        bitmap.recycle()
                        return@setOnImageAvailableListener
                    }
                }
                lastFrameSig = sig
                lastSentFrameMs = now

                val out = ByteArrayOutputStream()
                cropped.compress(Bitmap.CompressFormat.JPEG, adaptiveQuality, out)
                val bytes = out.toByteArray()
                latestJpegBytes = bytes
                frameSeq++
                geminiClient?.sendScreenFrameJpeg(bytes)
                cropped.recycle()
                bitmap.recycle()
            } catch (_: Throwable) {
            } finally {
                image.close()
            }
        }, handler)

        val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                mainHandler.post {
                    if (isRunning) {
                        stopEverything()
                        stopSelf()
                    }
                }
            }
        }
        projectionCallback = callback
        projection.registerCallback(callback, handler)

        virtualDisplay = projection.createVirtualDisplay(
            "GliderScreen",
            scaledW,
            scaledH,
            densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            handler
        )
    }

    private fun waitForFreshFrame(seqBefore: Long, timeoutMs: Long = 650L): ByteArray? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (isRunning && frameSeq <= seqBefore && System.currentTimeMillis() < deadline) {
            try { Thread.sleep(45L) } catch (_: InterruptedException) { break }
        }
        return latestJpegBytes
    }

    @SuppressLint("MissingPermission")
    private fun startMicCapture16k() {
        val sampleRate = 16000
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val record = AudioRecord(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minBuf, 2560)
        )
        audioRecord = record
        record.startRecording()

        micThread = Thread {
            // 30ms chunks (960 bytes @ 16 kHz mono int16) per Google Live API best practices
            val buffer = ByteArray(960)
            while (isRunning && record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                val read = record.read(buffer, 0, buffer.size)
                if (read <= 0) continue
                if (!micMuted) {
                    val now = System.currentTimeMillis()
                    if (pcmRms(buffer, read) >= 520.0) {
                        markActivity()
                    } else if (lastActivityMs > 0L && (now - lastActivityMs) >= 120_000L) {
                        micMuted = true
                        idleQuotaSaved = true
                        geminiClient?.sendAudioStreamEnd()
                        mainHandler.post {
                            if (isRunning) {
                                overlay?.showBubble("Idle 2m — mic paused")
                                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                                nm.notify(NOTIF_ID, buildNotification())
                            }
                        }
                        continue
                    }
                    geminiClient?.sendPcmAudio16k(buffer.copyOf(read))
                }
            }
        }.apply { start() }
    }

    private fun initAudioTrack24k() {
        val sampleRate = 24000
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        audioTrack = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(minBuf, 4096))
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
            .apply { play() }
    }

    private fun stopEverything() {
        isRunning = false
        micMuted = false
        forceNextFrame = false
        projectionStarted = false
        latestJpegBytes = null
        lastFrameSig = null
        sketchClient = null
        actionExecutor?.shutdownNow()
        actionExecutor = null
        geminiClient?.close()
        geminiClient = null
        overlay?.hide()
        overlay = null

        audioRecord?.apply {
            try { stop() } catch (_: Exception) {}
            release()
        }
        audioRecord = null
        micThread = null

        audioTrack?.apply {
            try { pause(); flush(); stop() } catch (_: Exception) {}
            release()
        }
        audioTrack = null

        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null
        val cb = projectionCallback
        projectionCallback = null
        mediaProjection?.apply {
            if (cb != null) {
                try { unregisterCallback(cb) } catch (_: Exception) {}
            }
            try { stop() } catch (_: Exception) {}
        }
        mediaProjection = null
        captureThread?.quitSafely()
        captureThread = null
    }

    private fun createNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Glider Live Agent",
            NotificationManager.IMPORTANCE_LOW
        )
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val stopIntent = Intent(this, GliderAgentService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            0,
            stopIntent,
            PendingIntent.FLAG_IMMUTABLE
        )
        val muteIntent = Intent(this, GliderAgentService::class.java).apply {
            action = ACTION_TOGGLE_MUTE
        }
        val mutePending = PendingIntent.getService(
            this,
            1,
            muteIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val activeLabel = ModelManager.displayName(ModelManager.activeLiveModel)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Glider is active")
            .setContentText(if (micMuted) "Mic muted · $activeLabel" else "$activeLabel · Fast Control")
            .setOngoing(true)
            .addAction(android.R.drawable.ic_lock_silent_mode, if (micMuted) "Unmute" else "Mute", mutePending)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPending)
            .build()
    }

    override fun onDestroy() {
        stopEverything()
        super.onDestroy()
    }
}
