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
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/**
 * Background Foreground Service powering Glider across ANY Android app:
 * - Captures real screen frames via MediaProjection at <= 1 FPS
 * - Streams 16kHz PCM mic audio via AudioRecord
 * - Plays 24kHz PCM voice output via AudioTrack
 * - Moves the floating overlay cursor and dispatches real OS touches via AccessibilityService
 */
class GliderAgentService : Service() {

    companion object {
        const val ACTION_START = "com.glider.agent.ACTION_START"
        const val ACTION_STOP = "com.glider.agent.ACTION_STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val EXTRA_SPEAK_REPLIES = "speak_replies"
        const val EXTRA_SHARE_SCREEN = "share_screen"
        const val EXTRA_PLANNING = "planning"
        private const val CHANNEL_ID = "glider_live_channel"
        private const val NOTIF_ID = 1001

        @Volatile
        var isRunning: Boolean = false
            private set
    }

    private var speakReplies = true
    private var shareScreenImages = true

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
            ACTION_START -> {
                speakReplies = intent.getBooleanExtra(EXTRA_SPEAK_REPLIES, true)
                shareScreenImages = intent.getBooleanExtra(EXTRA_SHARE_SCREEN, true)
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

    private fun startEverything(resultCode: Int, resultData: Intent) {
        isRunning = true
        createNotificationChannel()
        startForeground(NOTIF_ID, buildNotification())

        val metrics = DisplayMetrics()
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)
        screenW = metrics.widthPixels
        screenH = metrics.heightPixels

        overlay = GliderOverlayManager(this) {
            stopEverything()
            stopSelf()
        }.apply { show() }

        initAudioTrack24k()

        val apiKey = ApiKeyStore.resolve(this)
        if (apiKey.isBlank()) {
            android.widget.Toast.makeText(
                this,
                "Missing Gemini API key. Open Glider to add one.",
                android.widget.Toast.LENGTH_LONG
            ).show()
            stopEverything()
            stopSelf()
            return
        }

        geminiClient = GeminiLiveClient(
            apiKey = apiKey,
            listener = object : GeminiLiveClient.Listener {
                override fun onSocketOpen() {
                    if (!isRunning) return
                    overlay?.showBubble("Setting up...")
                }

                override fun onReady() {
                    if (!isRunning) return
                    overlay?.showBubble("Listening")
                    if (shareScreenImages) {
                        try {
                            startScreenProjection(resultCode, resultData, metrics.densityDpi)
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
                    executeAndroidAction(id, name, args)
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

    private fun executeAndroidAction(callId: String, name: String, args: JSONObject) {
        val acc = GliderAccessibilityService.instance
        if (acc == null) {
            geminiClient?.sendToolResponse(callId, name, JSONObject().put("error", "accessibility_disabled"))
            return
        }

        when (name) {
            "tap" -> {
                val px = (args.optDouble("x", 500.0) / 1000.0 * screenW).toFloat()
                val py = (args.optDouble("y", 500.0) / 1000.0 * screenH).toFloat()
                val label = args.optString("label", "Tap")
                overlay?.moveCursor(px.toInt(), py.toInt(), label)
                acc.tap(px, py)
            }
            "swipe_drag" -> {
                val x1 = (args.optDouble("x1", 500.0) / 1000.0 * screenW).toFloat()
                val y1 = (args.optDouble("y1", 700.0) / 1000.0 * screenH).toFloat()
                val x2 = (args.optDouble("x2", 500.0) / 1000.0 * screenW).toFloat()
                val y2 = (args.optDouble("y2", 300.0) / 1000.0 * screenH).toFloat()
                overlay?.moveCursor(x2.toInt(), y2.toInt(), args.optString("label", "Moving"))
                acc.swipeDrag(x1, y1, x2, y2)
            }
            "type_text" -> {
                val text = args.optString("text", "")
                overlay?.showBubble(text.take(28))
                acc.typeText(text)
            }
            "open_app" -> {
                val appName = args.optString("appName", "")
                overlay?.showBubble("Opening $appName")
                acc.openApp(appName)
            }
            "press_home" -> {
                overlay?.showBubble("Home")
                acc.pressHome()
            }
            "press_back" -> {
                overlay?.showBubble("Back")
                acc.pressBack()
            }
        }

        geminiClient?.sendToolResponse(callId, name, JSONObject().put("status", "ok"))
    }

    private fun startScreenProjection(resultCode: Int, data: Intent, densityDpi: Int) {
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = mpm.getMediaProjection(resultCode, data) ?: return
        mediaProjection = projection

        val scaledW = 540
        val scaledH = (scaledW.toFloat() * screenH / screenW).toInt()
        val reader = ImageReader.newInstance(scaledW, scaledH, PixelFormat.RGBA_8888, 2)
        imageReader = reader

        val thread = HandlerThread("GliderCapture").also { it.start() }
        captureThread = thread
        val handler = Handler(thread.looper)

        reader.setOnImageAvailableListener({ r ->
            val now = System.currentTimeMillis()
            val image = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                // Enforce <= 1 FPS to Gemini Live
                if (now - lastFrameMs < 1050) return@setOnImageAvailableListener
                lastFrameMs = now
                val plane = image.planes[0]
                val buffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val rowPadding = rowStride - pixelStride * scaledW
                val bitmap = Bitmap.createBitmap(
                    scaledW + rowPadding / pixelStride,
                    scaledH,
                    Bitmap.Config.ARGB_8888
                )
                bitmap.copyPixelsFromBuffer(buffer)
                val cropped = Bitmap.createBitmap(bitmap, 0, 0, scaledW, scaledH)
                val out = ByteArrayOutputStream()
                cropped.compress(Bitmap.CompressFormat.JPEG, 65, out)
                geminiClient?.sendScreenFrameJpeg(out.toByteArray())
                cropped.recycle()
                bitmap.recycle()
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
        audioRecord = record
        record.startRecording()

        micThread = Thread {
            val buffer = ByteArray(3200) // ~100ms chunk
            while (isRunning && record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                val read = record.read(buffer, 0, buffer.size)
                if (read > 0) {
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
            .setBufferSizeInBytes(maxOf(minBuf, 8192))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
            .apply { play() }
    }

    private fun stopEverything() {
        isRunning = false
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
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Glider is active")
            .setContentText("Listening in the background with Gemini 4 Live")
            .setOngoing(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPending)
            .build()
    }

    override fun onDestroy() {
        stopEverything()
        super.onDestroy()
    }
}
