package com.glider.agent

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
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
 * Draws two real floating Android system overlays over ANY app:
 * 1. Top-left clickable red live timer pill (00:00) — tap to stop session.
 * 2. Non-touch-blocking floating Glider cursor + speech bubble that smoothly
 *    glides to the exact screen coordinates before Accessibility taps or drags.
 */
class GliderOverlayManager(
    private val context: Context,
    private val onStopClicked: () -> Unit,
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var drawView: GliderDrawOverlayView? = null
    private var timerPill: TextView? = null
    private var cursorContainer: LinearLayout? = null
    private var cursorBubble: TextView? = null
    private var cursorParams: WindowManager.LayoutParams? = null
    private var startedAtMs = 0L
    private var timerRunning = false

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

            // 0. Full-screen transparent drawing overlay (non-touch-blocking)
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

            // 1. Clickable top-left red live pill
            val pill = TextView(context).apply {
                text = "● 00:00"
                textSize = 11f
                setTextColor(Color.WHITE)
                setPadding(24, 8, 24, 8)
                background = GradientDrawable().apply {
                    cornerRadius = 999f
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
                x = 120
                y = 44
            }
            windowManager.addView(pill, pillParams)
            timerPill = pill

            // 2. Non-touch-blocking floating cursor + bubble
            val bubble = TextView(context).apply {
                text = "Connecting..."
                textSize = 12f
                setTextColor(Color.WHITE)
                setPadding(24, 12, 24, 12)
                background = GradientDrawable().apply {
                    cornerRadius = 24f
                    setColor(Color.parseColor("#CC0B0F15"))
                }
            }
            val pointer = TextView(context).apply {
                text = "▶"
                textSize = 20f
                setTextColor(Color.WHITE)
                setShadowLayer(8f, 0f, 3f, Color.parseColor("#AA000000"))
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
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = 420
                y = 900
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
        mainHandler.post {
            drawView?.addShape(shape)
        }
    }

    fun clearDrawings() {
        mainHandler.post {
            drawView?.clearAll()
        }
    }

    fun moveCursor(targetX: Int, targetY: Int, bubbleText: String? = null) {
        mainHandler.post {
            val view = cursorContainer ?: return@post
            val params = cursorParams ?: return@post
            if (!bubbleText.isNullOrBlank()) {
                cursorBubble?.text = bubbleText
                cursorBubble?.visibility = View.VISIBLE
            }
            val startX = params.x
            val startY = params.y
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 320
                interpolator = DecelerateInterpolator()
                addUpdateListener { anim ->
                    val f = anim.animatedValue as Float
                    params.x = (startX + (targetX - startX) * f).toInt()
                    params.y = (startY + (targetY - startY) * f).toInt()
                    try {
                        windowManager.updateViewLayout(view, params)
                    } catch (_: Exception) {
                    }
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
            mainHandler.removeCallbacks(timerTick)
            drawView?.let {
                try { windowManager.removeView(it) } catch (_: Exception) {}
            }
            timerPill?.let {
                try { windowManager.removeView(it) } catch (_: Exception) {}
            }
            cursorContainer?.let {
                try { windowManager.removeView(it) } catch (_: Exception) {}
            }
            drawView = null
            timerPill = null
            cursorContainer = null
            cursorBubble = null
            cursorParams = null
        }
    }
}
