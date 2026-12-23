package com.glider.agent

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Clean floating Android system overlay over ANY app:
 * 0. Full-screen non-touch-blocking drawing canvas ([GliderDrawOverlayView])
 * 1. Top-left clickable red live timer pill (● 00:00) — tap to stop immediately
 * 2. Pixel-aligned non-touch-blocking gliding cursor + short bubble (clamped inside screen bounds)
 */
class GliderOverlayManager(
    private val context: Context,
    private val onStopClicked: () -> Unit,
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    var cursorDurationMs: Long = 220L

    private var drawView: GliderDrawOverlayView? = null
    private var timerPill: TextView? = null
    private var cursorContainer: LinearLayout? = null
    private var cursorBubble: TextView? = null
    private var cursorParams: WindowManager.LayoutParams? = null

    private var startedAtMs = 0L
    private var timerRunning = false
    private var activeAnimator: ValueAnimator? = null

    private val timerTick = object : Runnable {
        override fun run() {
            if (!timerRunning) return
            val elapsed = ((System.currentTimeMillis() - startedAtMs) / 1000).toInt()
            val m = elapsed / 60
            val s = elapsed % 60
            timerPill?.text = String.format("● %02d:%02d", m, s)
            mainHandler.postDelayed(this, 1000)
        }
    }

    fun show() {
        mainHandler.post {
            if (timerPill != null) return@post

            // 0. Full-screen transparent drawing overlay (non-touch-blocking, exact real screen coords)
            val canvasOverlay = GliderDrawOverlayView(context)
            val drawParams = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            )
            windowManager.addView(canvasOverlay, drawParams)
            drawView = canvasOverlay

            // 1. Clean top-left red emergency stop pill ONLY
            val pill = TextView(context).apply {
                text = "● 00:00"
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                setPadding(dp(12), dp(6), dp(12), dp(6))
                background = GradientDrawable().apply {
                    cornerRadius = dp(999).toFloat()
                    setColor(Color.parseColor("#DC2626"))
                }
                setOnClickListener { onStopClicked() }
            }
            val pillParams = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = dp(16)
                y = dp(38)
            }
            windowManager.addView(pill, pillParams)
            timerPill = pill

            // 2. Non-touch-blocking gliding cursor + bubble aligned to real screen coordinates
            val bubble = TextView(context).apply {
                text = "Connecting..."
                textSize = 12f
                setTextColor(Color.WHITE)
                setPadding(dp(10), dp(6), dp(10), dp(6))
                background = GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat()
                    setColor(Color.parseColor("#D90B0F15"))
                }
            }
            val pointer = TextView(context).apply {
                text = "▶"
                textSize = 18f
                setTextColor(Color.WHITE)
                setShadowLayer(8f, 0f, 3f, Color.parseColor("#AA000000"))
                setPadding(0, 0, dp(4), 0)
            }
            val container = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(pointer)
                addView(bubble)
            }
            val cParams = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = 360
                y = 850
            }
            windowManager.addView(container, cParams)
            cursorContainer = container
            cursorBubble = bubble
            cursorParams = cParams

            startedAtMs = System.currentTimeMillis()
            timerRunning = true
            mainHandler.post(timerTick)
        }
    }

    fun drawShape(shape: GliderDrawOverlayView.Shape) {
        mainHandler.post { drawView?.addShape(shape) }
    }

    fun clearDrawings() {
        mainHandler.post { drawView?.clearAll() }
    }

    fun restyleDrawings(color: Int) {
        mainHandler.post { drawView?.restyleAll(color) }
    }

    fun moveCursor(targetX: Int, targetY: Int, bubbleText: String? = null) {
        mainHandler.post {
            val view = cursorContainer ?: return@post
            val params = cursorParams ?: return@post
            if (!bubbleText.isNullOrBlank()) {
                cursorBubble?.text = bubbleText
                cursorBubble?.visibility = View.VISIBLE
            }
            val realW: Int
            val realH: Int
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                val bounds = windowManager.currentWindowMetrics.bounds
                realW = bounds.width()
                realH = bounds.height()
            } else {
                val dm = context.resources.displayMetrics
                realW = dm.widthPixels
                realH = dm.heightPixels
            }
            val clampedX = targetX.coerceIn(dp(6), maxOf(dp(6), realW - dp(120)))
            val clampedY = targetY.coerceIn(dp(24), maxOf(dp(24), realH - dp(56)))

            activeAnimator?.cancel()
            val startX = params.x
            val startY = params.y
            val dur = cursorDurationMs.coerceIn(60L, 900L)
            activeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = dur
                interpolator = DecelerateInterpolator()
                addUpdateListener { anim ->
                    val f = anim.animatedValue as Float
                    params.x = (startX + (clampedX - startX) * f).toInt()
                    params.y = (startY + (clampedY - startY) * f).toInt()
                    try { windowManager.updateViewLayout(view, params) } catch (_: Exception) {}
                }
                start()
            }
        }
    }

    fun showBubble(text: String) {
        mainHandler.post {
            cursorBubble?.text = text
            cursorBubble?.visibility = View.VISIBLE
        }
    }

    fun hide() {
        mainHandler.post {
            timerRunning = false
            activeAnimator?.cancel()
            activeAnimator = null
            mainHandler.removeCallbacks(timerTick)
            listOf(drawView, timerPill, cursorContainer).forEach { v ->
                v?.let { try { windowManager.removeView(it) } catch (_: Exception) {} }
            }
            drawView = null
            timerPill = null
            cursorContainer = null
            cursorBubble = null
            cursorParams = null
        }
    }

    private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).toInt()
}
