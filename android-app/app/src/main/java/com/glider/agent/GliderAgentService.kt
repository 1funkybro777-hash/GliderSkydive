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
import android.content.pm.ServiceInfo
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
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Background Foreground Service powering Glider across ANY Android app:
 * - Zero media retention: live screen frames (720px JPEG) & 16kHz PCM mic audio are streamed
 *   strictly from RAM over TLS WebSocket and recycled immediately (never written to disk).
 * - Seamless voice <-> text collaboration mid-session.
 * - Speed presets: Deliberate, Balanced, Fast.
 * - Teaching Mode: guides visually with overlays & on-screen text replies without auto-tapping.
 * - 2-tier Safeguards: pauses risky actions for user Allow/Cancel confirmation.
 * - Emergency Stop & Pause/Resume controls directly on the floating overlay.
 */
class GliderAgentService : Service() {

    companion object {
        const val ACTION_START = "com.glider.agent.ACTION_START"
        const val ACTION_STOP = "com.glider.agent.ACTION_STOP"
        const val ACTION_SEND_TEXT = "com.glider.agent.ACTION_SEND_TEXT"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val EXTRA_SPEAK_REPLIES = "speak_replies"
        const val EXTRA_SHARE_SCREEN = "share_screen"
        const val EXTRA_PLANNING = "planning"
        const val EXTRA_TEACHING_MODE = "teaching_mode"
        const val EXTRA_SPEED_MODE = "speed_mode"
        const val EXTRA_CUSTOM_INSTRUCTIONS = "custom_instructions"
        const val EXTRA_SAFEGUARDS = "safeguards"
        const val EXTRA_TEXT_COMMAND = "text_command"

        private const val CHANNEL_ID = "glider_live_channel"
        private const val NOTIF_ID = 1001

        private val RISKY_CLICK_KEYWORDS = listOf(
            "uninstall", "delete", "remove", "erase", "factory reset", "format",
            "send", "post", "publish", "pay", "buy", "purchase", "confirm payment"
        )

        @Volatile
        var isRunning: Boolean = false
            private set
    }

    private var speakReplies = true
    private var shareScreenImages = true
    private var teachingMode = false
    private var speedMode = "balanced"
    private var customInstructions = ""
    private var safeguardsEnabled = true

    @Volatile
    private var isPaused = false
    @Volatile
    private var isMicMuted = false

    private var overlay: GliderOverlayManager? = null
    private var geminiClient: GeminiLiveClient? = null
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
    private var playbackExecutor: ExecutorService? = null

    private var screenW = 1080
    private var screenH = 2400
    private var lastFrameMs = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopEverything()
                stopSelf()
            }
            ACTION_SEND_TEXT -> {
                val text = intent.getStringExtra(EXTRA_TEXT_COMMAND)?.trim().orEmpty()
                if (isRunning && text.isNotEmpty()) {
                    geminiClient?.sendTextMessage(text)
                    overlay?.appendTranscript("You: $text", reset = true)
                }
            }
            ACTION_START -> {
                speakReplies = intent.getBooleanExtra(EXTRA_SPEAK_REPLIES, true)
                shareScreenImages = intent.getBooleanExtra(EXTRA_SHARE_SCREEN, true)
                teachingMode = intent.getBooleanExtra(EXTRA_TEACHING_MODE, false)
                speedMode = intent.getStringExtra(EXTRA_SPEED_MODE) ?: "balanced"
                customInstructions = intent.getStringExtra(EXTRA_CUSTOM_INSTRUCTIONS) ?: ""
                safeguardsEnabled = intent.getBooleanExtra(EXTRA_SAFEGUARDS, true)
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }
                if (!shareScreenImages) {
                    startEverything(Activity.RESULT_OK, resultData ?: Intent())
                } else if (resultCode == Activity.RESULT_OK && resultData != null) {
                    startEverything(resultCode, resultData)
                } else {
                    createNotificationChannel()
                    startAsForeground()
                    showToast("Screen capture permission is required while Live video control is on.")
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun cursorDurationMs(): Long = when (speedMode.lowercase()) {
        "fast" -> 110L
        "deliberate" -> 520L
        else -> 280L
    }

    private fun defaultSwipeMs(): Long = when (speedMode.lowercase()) {
        "fast" -> 220L
        "deliberate" -> 680L
        else -> 420L
    }

    private fun postNavWaitMs(): Long = when (speedMode.lowercase()) {
        "fast" -> 320L
        "deliberate" -> 1100L
        else -> 650L
    }

    private fun startEverything(resultCode: Int, resultData: Intent) {
        if (isRunning) {
            stopEverything()
        }
        isRunning = true
        isPaused = false
        isMicMuted = false
        createNotificationChannel()
        startAsForeground()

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

        overlay = GliderOverlayManager(
            context = this,
            onStopClicked = {
                stopEverything()
                stopSelf()
            },
            onPauseToggleClicked = {
                isPaused = !isPaused
                overlay?.setPausedState(isPaused)
                showToast(if (isPaused) "Glider paused" else "Glider resumed")
            },
            onMuteToggleClicked = {
                isMicMuted = !isMicMuted
                overlay?.setMutedState(isMicMuted)
            },
            onTextSubmitted = { text ->
                if (isRunning) {
                    geminiClient?.sendTextMessage(text)
                    overlay?.appendTranscript("You: $text", reset = true)
                }
            }
        ).apply {
            cursorDurationMs = this@GliderAgentService.cursorDurationMs()
            show()
        }

        initAudioTrack24k()
        actionExecutor = Executors.newSingleThreadExecutor()
        playbackExecutor = Executors.newSingleThreadExecutor()

        val apiKey = ApiKeyStore.resolve(this)
        if (apiKey.isBlank()) {
            showToast("Missing Gemini API key. Open Glider to add one.")
            stopEverything()
            stopSelf()
            return
        }

        geminiClient = GeminiLiveClient(
            apiKey = apiKey,
            teachingMode = teachingMode,
            speedMode = speedMode,
            customInstructions = customInstructions,
            safeguardsEnabled = safeguardsEnabled,
            listener = object : GeminiLiveClient.Listener {
                override fun onSocketOpen() {
                    if (!isRunning) return
                    overlay?.showBubble("Setting up...")
                }

                override fun onReady() {
                    if (!isRunning) return
                    val readyLabel = if (teachingMode) "Teaching Mode" else "Listening"
                    overlay?.showBubble(readyLabel)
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
                }

                override fun onAudioChunk(pcm24k: ByteArray) {
                    if (!speakReplies || isPaused) return
                    val track = audioTrack ?: return
                    val exec = playbackExecutor
                    if (exec != null && !exec.isShutdown) {
                        exec.execute {
                            try {
                                track.write(pcm24k, 0, pcm24k.size)
                            } catch (_: Exception) {
                            }
                        }
                    } else {
                        try {
                            track.write(pcm24k, 0, pcm24k.size)
                        } catch (_: Exception) {
                        }
                    }
                }

                override fun onOutputTranscript(text: String) {
                    overlay?.appendTranscript(text)
                }

                override fun onTurnComplete() {
                    overlay?.resetTranscriptBuffer()
                }

                override fun onInterrupted() {
                    overlay?.resetTranscriptBuffer()
                    audioTrack?.pause()
                    audioTrack?.flush()
                    audioTrack?.play()
                }

                override fun onToolCall(id: String, name: String, args: JSONObject) {
                    val exec = actionExecutor
                    if (exec != null && !exec.isShutdown) {
                        exec.execute { executeAndroidAction(id, name, args) }
                    } else {
                        executeAndroidAction(id, name, args)
                    }
                }

                override fun onError(message: String) {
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

    private fun parsePoints(arr: JSONArray?): List<Pair<Float, Float>> {
        if (arr == null) return emptyList()
        val list = ArrayList<Pair<Float, Float>>(arr.length())
        for (i in 0 until arr.length()) {
            val pt = arr.optJSONObject(i) ?: continue
            list.add(normToPxX(pt.optDouble("x", 500.0)) to normToPxY(pt.optDouble("y", 500.0)))
        }
        return list
    }

    /** Blocks the action worker until the user taps Allow Once or Cancel on the safeguard overlay. */
    private fun requestUserApproval(title: String, detail: String): Boolean {
        val latch = CountDownLatch(1)
        val approved = AtomicBoolean(false)
        overlay?.showConfirmPrompt(title, detail) { allow ->
            approved.set(allow)
            latch.countDown()
        }
        return try {
            val completed = latch.await(45L, TimeUnit.SECONDS)
            if (!completed) {
                overlay?.dismissConfirmPrompt()
                false
            } else {
                approved.get()
            }
        } catch (_: InterruptedException) {
            overlay?.dismissConfirmPrompt()
            false
        }
    }

    private fun isRiskyClickQuery(query: String): Boolean {
        val q = query.lowercase().trim()
        return RISKY_CLICK_KEYWORDS.any { q.contains(it) }
    }

    private fun executeAndroidAction(callId: String, name: String, args: JSONObject) {
        val response = JSONObject()

        if (isPaused) {
            geminiClient?.sendToolResponse(callId, name, response.put("error", "session_paused_by_user"))
            return
        }

        // Overlay drawing tools work even without AccessibilityService and in Teaching Mode.
        when (name) {
            "draw_shape" -> {
                val ok = handleDrawShape(args)
                response.put("status", if (ok) "drawn" else "invalid_shape")
                geminiClient?.sendToolResponse(callId, name, response)
                return
            }
            "clear_drawings" -> {
                overlay?.clearDrawings()
                overlay?.showBubble("Cleared drawings")
                geminiClient?.sendToolResponse(callId, name, response.put("status", "cleared"))
                return
            }
            "wait" -> {
                val ms = args.optLong("ms", postNavWaitMs()).coerceIn(200L, 5000L)
                overlay?.showBubble("Waiting...")
                try { Thread.sleep(ms) } catch (_: InterruptedException) {}
                geminiClient?.sendToolResponse(callId, name, response.put("status", "waited").put("ms", ms))
                return
            }
        }

        val acc = GliderAccessibilityService.instance
        if (acc == null) {
            geminiClient?.sendToolResponse(callId, name, JSONObject().put("error", "accessibility_disabled"))
            return
        }

        // In Teaching Mode, read-only tools are allowed, but direct actions are blocked.
        val readOnlyTools = setOf("get_screen_elements", "list_apps")
        if (teachingMode && name !in readOnlyTools) {
            response
                .put("blocked", "teaching_mode")
                .put("hint", "Teaching Mode is ON. Do not tap for the user. Use draw_shape (circle/arrow/rect/text) and explain what to tap.")
            geminiClient?.sendToolResponse(callId, name, response)
            return
        }

        // 2-Tier Safeguards: pause and ask user before risky actions.
        if (safeguardsEnabled) {
            when (name) {
                "uninstall_app" -> {
                    val target = args.optString("appName", "app")
                    if (!requestUserApproval("Uninstall $target?", "Glider wants to open the uninstall dialog for \"$target\".")) {
                        geminiClient?.sendToolResponse(callId, name, response.put("cancelled", "user_denied"))
                        return
                    }
                }
                "click_text" -> {
                    val q = args.optString("query", "")
                    if (isRiskyClickQuery(q)) {
                        if (!requestUserApproval("Tap \"$q\"?", "This action may delete data, uninstall an app, send/post publicly, or make a payment.")) {
                            geminiClient?.sendToolResponse(callId, name, response.put("cancelled", "user_denied"))
                            return
                        }
                    }
                }
            }
        }

        try {
            when (name) {
                "tap" -> {
                    val px = normToPxX(args.optDouble("x", 500.0))
                    val py = normToPxY(args.optDouble("y", 500.0))
                    val label = args.optString("label", "Tap")
                    overlay?.moveCursor(px.toInt(), py.toInt(), label)
                    val ok = acc.tap(px, py)
                    response.put("status", if (ok) "ok" else "gesture_failed")
                }
                "double_tap" -> {
                    val px = normToPxX(args.optDouble("x", 500.0))
                    val py = normToPxY(args.optDouble("y", 500.0))
                    val label = args.optString("label", "Double tap")
                    overlay?.moveCursor(px.toInt(), py.toInt(), label)
                    val ok = acc.doubleTap(px, py)
                    response.put("status", if (ok) "ok" else "gesture_failed")
                }
                "long_press" -> {
                    val px = normToPxX(args.optDouble("x", 500.0))
                    val py = normToPxY(args.optDouble("y", 500.0))
                    val dur = args.optLong("durationMs", 700L)
                    overlay?.moveCursor(px.toInt(), py.toInt(), args.optString("label", "Hold"))
                    val ok = acc.longPress(px, py, dur)
                    response.put("status", if (ok) "ok" else "gesture_failed")
                }
                "swipe_drag" -> {
                    val x1 = normToPxX(args.optDouble("x1", 500.0))
                    val y1 = normToPxY(args.optDouble("y1", 700.0))
                    val x2 = normToPxX(args.optDouble("x2", 500.0))
                    val y2 = normToPxY(args.optDouble("y2", 300.0))
                    val dur = args.optLong("durationMs", defaultSwipeMs())
                    overlay?.moveCursor(x2.toInt(), y2.toInt(), args.optString("label", "Swiping"))
                    val ok = acc.swipeDrag(x1, y1, x2, y2, dur)
                    response.put("status", if (ok) "ok" else "gesture_failed")
                }
                "scroll" -> {
                    val dir = args.optString("direction", "down")
                    overlay?.showBubble("Scrolling $dir")
                    val ok = acc.scroll(dir, screenW, screenH)
                    response.put("status", if (ok) "ok" else "gesture_failed").put("direction", dir)
                }
                "draw_touch_path" -> {
                    val pts = parsePoints(args.optJSONArray("points"))
                    val dur = args.optLong("durationMs", 950L)
                    if (pts.size >= 2) {
                        overlay?.moveCursor(pts.last().first.toInt(), pts.last().second.toInt(), args.optString("label", "Drawing"))
                        val ok = acc.drawGesture(pts, dur)
                        response.put("status", if (ok) "ok" else "gesture_failed").put("pointsCount", pts.size)
                    } else {
                        response.put("error", "need_at_least_2_points")
                    }
                }
                "draw_touch_shape" -> {
                    val shape = args.optString("shape", "circle")
                    val cx = normToPxX(args.optDouble("x", 500.0))
                    val cy = normToPxY(args.optDouble("y", 500.0))
                    val baseR = args.optDouble("radius", 180.0).coerceIn(20.0, 450.0)
                    val rx = (args.optDouble("radiusX", baseR).coerceIn(20.0, 460.0) / 1000.0 * minOf(screenW, screenH)).toFloat()
                    val ry = (args.optDouble("radiusY", baseR).coerceIn(20.0, 460.0) / 1000.0 * minOf(screenW, screenH)).toFloat()
                    val dur = args.optLong("durationMs", 1400L)
                    val label = args.optString("label", "Drawing $shape")
                    overlay?.showBubble(label.take(28))
                    val strokesDone = acc.drawTouchShape(shape, cx, cy, rx, ry, dur) { px, py ->
                        overlay?.moveCursor(px.toInt(), py.toInt(), label.take(24))
                    }
                    response.put("status", "drawn").put("shape", shape).put("strokesCompleted", strokesDone)
                }
                "type_text" -> {
                    val text = args.optString("text", "")
                    val submit = args.optBoolean("submit", false)
                    overlay?.showBubble(text.take(28))
                    val ok = acc.typeText(text, submit)
                    response.put("status", if (ok) "ok" else "no_editable_field")
                }
                "clear_text" -> {
                    overlay?.showBubble("Clearing text")
                    val ok = acc.clearText()
                    response.put("status", if (ok) "ok" else "no_editable_field")
                }
                "set_clipboard" -> {
                    val text = args.optString("text", "")
                    val ok = acc.setClipboard(text)
                    overlay?.showBubble("Copied")
                    response.put("status", if (ok) "ok" else "clipboard_failed")
                }
                "get_screen_elements" -> {
                    val tree = acc.getScreenTree(screenW, screenH)
                    response.put("status", "ok").put("elements", tree)
                }
                "click_text" -> {
                    val query = args.optString("query", "")
                    overlay?.showBubble("Clicking $query".take(28))
                    val result = acc.clickByText(query)
                    response.put("result", result)
                }
                "press_home" -> {
                    overlay?.showBubble("Home")
                    acc.pressHome()
                    response.put("status", "ok")
                }
                "press_back" -> {
                    overlay?.showBubble("Back")
                    acc.pressBack()
                    response.put("status", "ok")
                }
                "open_recents" -> {
                    overlay?.showBubble("Recents")
                    acc.openRecents()
                    response.put("status", "ok")
                }
                "open_notifications" -> {
                    overlay?.showBubble("Notifications")
                    acc.openNotifications()
                    response.put("status", "ok")
                }
                "open_quick_settings" -> {
                    overlay?.showBubble("Quick Settings")
                    acc.openQuickSettings()
                    response.put("status", "ok")
                }
                "open_app" -> {
                    val appName = args.optString("appName", "")
                    overlay?.showBubble("Opening $appName".take(28))
                    val ok = acc.openApp(appName)
                    if (ok) {
                        try { Thread.sleep(postNavWaitMs()) } catch (_: InterruptedException) {}
                        response.put("status", "opened").put("elements", acc.getScreenTree(screenW, screenH, maxNodes = 45))
                    } else {
                        response.put("status", "app_not_found")
                    }
                }
                "list_apps" -> {
                    val apps = acc.listInstalledApps()
                    val arr = JSONArray()
                    apps.forEach { arr.put(it) }
                    response.put("status", "ok").put("apps", arr)
                }
                "open_url" -> {
                    val url = args.optString("url", "")
                    overlay?.showBubble("Opening link")
                    val ok = acc.openUrl(url)
                    response.put("status", if (ok) "opened" else "invalid_url")
                }
                "open_app_info" -> {
                    val appName = args.optString("appName", "")
                    overlay?.showBubble("App info: $appName".take(28))
                    val ok = acc.openAppInfo(appName)
                    response.put("status", if (ok) "opened" else "app_not_found")
                }
                "uninstall_app" -> {
                    val appName = args.optString("appName", "")
                    overlay?.showBubble("Uninstall $appName".take(28))
                    val res = acc.uninstallApp(appName)
                    response.put("result", res)
                }
                else -> {
                    response.put("error", "unknown_tool:$name")
                }
            }
        } catch (e: Exception) {
            response.put("error", e.message ?: "action_failed")
        }

        geminiClient?.sendToolResponse(callId, name, response)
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
                val r = (args.optDouble("radius", 75.0).coerceIn(10.0, 480.0) / 1000.0 * minDim).toFloat()
                GliderDrawOverlayView.Shape.Circle(cx, cy, r, color, strokeWidth, label)
            }
            "oval", "ellipse" -> {
                val cx = normToPxX(args.optDouble("x", 500.0))
                val cy = normToPxY(args.optDouble("y", 500.0))
                val baseR = args.optDouble("radius", 90.0).coerceIn(10.0, 480.0)
                val rx = (args.optDouble("radiusX", baseR * 1.25).coerceIn(10.0, 480.0) / 1000.0 * minDim).toFloat()
                val ry = (args.optDouble("radiusY", baseR * 0.85).coerceIn(10.0, 480.0) / 1000.0 * minDim).toFloat()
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
            "path", "freehand", "line" -> {
                val pts = parsePoints(args.optJSONArray("points")).map { PointF(it.first, it.second) }
                if (pts.size < 2) return false
                GliderDrawOverlayView.Shape.FreePath(pts, color, strokeWidth, label)
            }
            else -> {
                // Use mathematically exact GliderShapeMath for heart, star, triangle, smiley, sun, flower, spiral, wave, etc.
                val cx = normToPxX(args.optDouble("x", 500.0))
                val cy = normToPxY(args.optDouble("y", 500.0))
                val baseR = args.optDouble("radius", 140.0).coerceIn(20.0, 460.0)
                val rx = (args.optDouble("radiusX", baseR).coerceIn(20.0, 460.0) / 1000.0 * minDim).toFloat()
                val ry = (args.optDouble("radiusY", baseR).coerceIn(20.0, 460.0) / 1000.0 * minDim).toFloat()
                val strokes = GliderShapeMath.generateStrokes(kind, cx, cy, rx, ry)
                GliderDrawOverlayView.Shape.MultiStroke(strokes, cx - rx, cy - ry - 16f, color, strokeWidth, label)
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

        // Higher-resolution live video (720px wide, quality 75) for much better UI targeting accuracy.
        val scaledW = 720
        val scaledH = (scaledW.toFloat() * screenH / screenW).toInt().coerceAtLeast(1)
        val reader = ImageReader.newInstance(scaledW, scaledH, PixelFormat.RGBA_8888, 2)
        imageReader = reader

        val thread = HandlerThread("GliderCapture").also { it.start() }
        captureThread = thread
        val handler = Handler(thread.looper)

        reader.setOnImageAvailableListener({ r ->
            val now = System.currentTimeMillis()
            val image = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            var bitmap: Bitmap? = null
            var cropped: Bitmap? = null
            try {
                // Zero media retention: frames live strictly in RAM and recycle immediately.
                if (isPaused || now - lastFrameMs < 1000L) return@setOnImageAvailableListener
                lastFrameMs = now
                val plane = image.planes[0]
                val buffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                if (pixelStride <= 0 || rowStride <= 0) return@setOnImageAvailableListener
                val rowPadding = rowStride - pixelStride * scaledW
                bitmap = Bitmap.createBitmap(
                    scaledW + rowPadding / pixelStride,
                    scaledH,
                    Bitmap.Config.ARGB_8888
                )
                bitmap.copyPixelsFromBuffer(buffer)
                cropped = if (bitmap.width == scaledW) {
                    bitmap
                } else {
                    Bitmap.createBitmap(bitmap, 0, 0, scaledW, scaledH)
                }
                val out = ByteArrayOutputStream()
                cropped.compress(Bitmap.CompressFormat.JPEG, 75, out)
                geminiClient?.sendScreenFrameJpeg(out.toByteArray())
            } catch (_: Exception) {
                // Drop a bad frame instead of killing live vision.
            } finally {
                if (cropped != null && cropped !== bitmap) cropped.recycle()
                bitmap?.recycle()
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
            maxOf(minBuf, 4096)
        )
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            throw IllegalStateException("Microphone could not be initialized")
        }
        audioRecord = record
        record.startRecording()

        micThread = Thread {
            val buffer = ByteArray(3200) // ~100ms chunk (RAM only, zero retention)
            val silence = ByteArray(3200)
            while (isRunning && record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                val read = record.read(buffer, 0, buffer.size)
                if (read > 0) {
                    // Keep sending frames while muted/paused so Gemini does not close the idle socket.
                    if (!isMicMuted && !isPaused) {
                        geminiClient?.sendPcmAudio16k(buffer.copyOf(read))
                    } else {
                        geminiClient?.sendPcmAudio16k(silence.copyOf(read))
                    }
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
            .setBufferSizeInBytes(maxOf(minBuf, 8192))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
            .apply { play() }
    }

    private fun stopEverything() {
        isRunning = false
        isPaused = false
        isMicMuted = false
        actionExecutor?.shutdownNow()
        actionExecutor = null
        playbackExecutor?.shutdownNow()
        playbackExecutor = null
        geminiClient?.close()
        geminiClient = null
        overlay?.hide()
        overlay = null

        audioRecord?.apply {
            try { stop() } catch (_: Exception) {}
            release()
        }
        audioRecord = null
        try {
            micThread?.join(400)
        } catch (_: Exception) {
        }
        micThread = null

        audioTrack?.apply {
            try { stop() } catch (_: Exception) {}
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

    private fun startAsForeground() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= 34) {
            val type = if (shareScreenImages) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            startForeground(NOTIF_ID, notification, type)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIF_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } else {
            startForeground(NOTIF_ID, notification)
        }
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
        val openApp = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Glider is active")
            .setContentText(if (teachingMode) "Teaching Mode · Zero media retention" else "Live control · Zero media retention")
            .setOngoing(true)
            .setContentIntent(openApp)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Emergency Stop", stopPending)
            .build()
    }

    override fun onDestroy() {
        stopEverything()
        super.onDestroy()
    }
}
