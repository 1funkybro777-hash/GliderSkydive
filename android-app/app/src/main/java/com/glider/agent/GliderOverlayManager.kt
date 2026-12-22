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
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Full floating Android system overlay engine over ANY app:
 * 0. Full-screen non-touch-blocking drawing canvas ([GliderDrawOverlayView])
 * 1. Top control bar:
 *    - Red Emergency Stop pill (■ 00:00)
 *    - Pause / Resume button (⏸ / ▶)
 *    - Mic Mute / Unmute button (🎤 / 🔇)
 *    - Quick Keyboard / Type button (⌨) for seamless voice <-> text switching
 * 2. Expandable mid-session floating text input bar
 * 3. Pixel-aligned non-touch-blocking gliding cursor + action bubble
 * 4. Bottom live transcript / Teaching Mode reply card
 * 5. 2-Tier Safeguard Confirmation card (Allow Once / Cancel) for risky actions
 */
class GliderOverlayManager(
    private val context: Context,
    private val onStopClicked: () -> Unit,
    private val onPauseToggleClicked: () -> Unit,
    private val onMuteToggleClicked: () -> Unit,
    private val onTextSubmitted: (String) -> Unit,
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    var cursorDurationMs: Long = 280L

    private var drawView: GliderDrawOverlayView? = null
    private var controlBar: LinearLayout? = null
    private var timerPill: TextView? = null
    private var pauseButton: TextView? = null
    private var muteButton: TextView? = null
    private var inputBar: LinearLayout? = null
    private var inputParams: WindowManager.LayoutParams? = null
    private var inputField: EditText? = null
    private var cursorContainer: LinearLayout? = null
    private var cursorBubble: TextView? = null
    private var cursorParams: WindowManager.LayoutParams? = null
    private var transcriptCard: TextView? = null
    private var confirmCard: LinearLayout? = null

    private var startedAtMs = 0L
    private var timerRunning = false
    private var activeAnimator: ValueAnimator? = null
    private var currentTranscript = ""

    private val clearTranscriptRunnable = Runnable {
        transcriptCard?.visibility = View.GONE
    }

    private val timerTick = object : Runnable {
        override fun run() {
            if (!timerRunning) return
            val elapsed = ((System.currentTimeMillis() - startedAtMs) / 1000).toInt()
            val m = elapsed / 60
            val s = elapsed % 60
            timerPill?.text = String.format("■ %02d:%02d", m, s)
            mainHandler.postDelayed(this, 1000)
        }
    }

    fun show() {
        mainHandler.post {
            if (controlBar != null) return@post

            // 0. Full-screen transparent drawing overlay (non-touch-blocking, full real screen coords)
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

            // 1. Top floating control bar: Stop | Pause | Mute | Type
            val bar = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val pill = TextView(context).apply {
                text = "■ 00:00"
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                setPadding(dp(12), dp(6), dp(12), dp(6))
                background = roundedBg("#DC2626", 999f)
                setOnClickListener { onStopClicked() }
            }
            bar.addView(pill)
            timerPill = pill

            val pauseBtn = makeIconChip("⏸") { onPauseToggleClicked() }
            bar.addView(pauseBtn, chipParams())
            pauseButton = pauseBtn

            val muteBtn = makeIconChip("🎤") { onMuteToggleClicked() }
            bar.addView(muteBtn, chipParams())
            muteButton = muteBtn

            val typeBtn = makeIconChip("⌨") { toggleTextInputBar() }
            bar.addView(typeBtn, chipParams())

            val barParams = WindowManager.LayoutParams(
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
            windowManager.addView(bar, barParams)
            controlBar = bar

            // 2. Non-touch-blocking gliding cursor + bubble aligned to real screen coordinates
            val bubble = TextView(context).apply {
                text = "Connecting..."
                textSize = 12f
                setTextColor(Color.WHITE)
                setPadding(dp(10), dp(6), dp(10), dp(6))
                background = roundedBg("#D90B0F15", 14f)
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

            // 3. Bottom on-screen text reply / Teaching Mode guidance card
            val tCard = TextView(context).apply {
                visibility = View.GONE
                textSize = 13f
                setTextColor(Color.WHITE)
                maxLines = 4
                setPadding(dp(14), dp(10), dp(14), dp(10))
                background = roundedBg("#E6161426", 16f, strokeColor = "#6366F1", strokeDp = 1)
            }
            val tParams = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                y = dp(48)
            }
            windowManager.addView(tCard, tParams)
            transcriptCard = tCard

            // 4. Hidden expandable mid-session typing bar (voice <-> text)
            val edit = EditText(context).apply {
                hint = "Type command for Glider..."
                setHintTextColor(Color.parseColor("#A8A4BE"))
                setTextColor(Color.WHITE)
                textSize = 14f
                isSingleLine = true
                imeOptions = EditorInfo.IME_ACTION_SEND
                background = null
                setPadding(dp(8), dp(8), dp(8), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnEditorActionListener { _, actionId, _ ->
                    if (actionId == EditorInfo.IME_ACTION_SEND) {
                        submitTypedCommand()
                        true
                    } else false
                }
            }
            val sendBtn = TextView(context).apply {
                text = "Send"
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                background = roundedBg("#5242D6", 10f)
                setOnClickListener { submitTypedCommand() }
            }
            val closeBtn = TextView(context).apply {
                text = "✕"
                textSize = 13f
                setTextColor(Color.parseColor("#C7C4DA"))
                setPadding(dp(10), dp(8), dp(6), dp(8))
                setOnClickListener { hideTextInputBar() }
            }
            val iBar = LinearLayout(context).apply {
                visibility = View.GONE
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(6), dp(10), dp(6))
                background = roundedBg("#F21A1829", 18f, strokeColor = "#5242D6", strokeDp = 1)
                addView(edit)
                addView(sendBtn)
                addView(closeBtn)
            }
            val iParams = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = dp(86)
                softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            }
            windowManager.addView(iBar, iParams)
            inputBar = iBar
            inputParams = iParams
            inputField = edit

            startedAtMs = System.currentTimeMillis()
            timerRunning = true
            mainHandler.post(timerTick)
        }
    }

    private fun makeIconChip(symbol: String, onClick: () -> Unit): TextView = TextView(context).apply {
        text = symbol
        textSize = 13f
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        setPadding(dp(10), dp(5), dp(10), dp(5))
        background = roundedBg("#CC1A1829", 999f, strokeColor = "#44FFFFFF", strokeDp = 1)
        setOnClickListener { onClick() }
    }

    private fun chipParams(): LinearLayout.LayoutParams = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.WRAP_CONTENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { marginStart = dp(6) }

    fun setPausedState(paused: Boolean) {
        mainHandler.post {
            pauseButton?.text = if (paused) "▶" else "⏸"
            pauseButton?.background = roundedBg(
                if (paused) "#D97706" else "#CC1A1829",
                999f,
                strokeColor = "#44FFFFFF",
                strokeDp = 1
            )
            if (paused) {
                cursorBubble?.text = "Paused"
                cursorBubble?.visibility = View.VISIBLE
            }
        }
    }

    fun setMutedState(muted: Boolean) {
        mainHandler.post {
            muteButton?.text = if (muted) "🔇" else "🎤"
            muteButton?.background = roundedBg(
                if (muted) "#DC2626" else "#CC1A1829",
                999f,
                strokeColor = "#44FFFFFF",
                strokeDp = 1
            )
        }
    }

    private fun toggleTextInputBar() {
        val bar = inputBar ?: return
        if (bar.visibility == View.VISIBLE) hideTextInputBar() else showTextInputBar()
    }

    fun showTextInputBar() {
        mainHandler.post {
            val bar = inputBar ?: return@post
            val params = inputParams ?: return@post
            val edit = inputField ?: return@post
            params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
            bar.visibility = View.VISIBLE
            try { windowManager.updateViewLayout(bar, params) } catch (_: Exception) {}
            edit.requestFocus()
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showSoftInput(edit, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun hideTextInputBar() {
        val bar = inputBar ?: return
        val params = inputParams ?: return
        val edit = inputField ?: return
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(edit.windowToken, 0)
        edit.clearFocus()
        params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        bar.visibility = View.GONE
        try { windowManager.updateViewLayout(bar, params) } catch (_: Exception) {}
    }

    private fun submitTypedCommand() {
        val text = inputField?.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return
        inputField?.text?.clear()
        hideTextInputBar()
        showBubble("Sent: ${text.take(22)}")
        onTextSubmitted(text)
    }

    /** Appends/replaces Gemini's live on-screen text reply (used in Teaching Mode & captions). */
    fun appendTranscript(chunk: String, reset: Boolean = false) {
        mainHandler.post {
            currentTranscript = if (reset) chunk.trim() else (currentTranscript + chunk).takeLast(240)
            if (currentTranscript.isBlank()) return@post
            transcriptCard?.text = currentTranscript
            transcriptCard?.visibility = View.VISIBLE
            mainHandler.removeCallbacks(clearTranscriptRunnable)
            mainHandler.postDelayed(clearTranscriptRunnable, 7500L)
        }
    }

    fun resetTranscriptBuffer() {
        mainHandler.post { currentTranscript = "" }
    }

    /** Displays a 2-tier safeguard confirmation dialog over the active app. */
    fun showConfirmPrompt(title: String, detail: String, onDecision: (Boolean) -> Unit) {
        mainHandler.post {
            dismissConfirmPromptInternal()

            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(18), dp(16), dp(18), dp(16))
                background = roundedBg("#F51E1B2E", 20f, strokeColor = "#F59E0B", strokeDp = 2)
                addView(TextView(context).apply {
                    text = "⚠ Safeguard Pause"
                    textSize = 12f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.parseColor("#FBBF24"))
                })
                addView(TextView(context).apply {
                    text = title
                    textSize = 16f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.WHITE)
                    setPadding(0, dp(4), 0, dp(4))
                })
                addView(TextView(context).apply {
                    text = detail
                    textSize = 13f
                    setTextColor(Color.parseColor("#D1CFE0"))
                    setPadding(0, 0, 0, dp(12))
                })
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.END
                }
                row.addView(TextView(context).apply {
                    text = "Cancel"
                    textSize = 13f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.WHITE)
                    setPadding(dp(16), dp(9), dp(16), dp(9))
                    background = roundedBg("#374151", 12f)
                    setOnClickListener {
                        dismissConfirmPromptInternal()
                        onDecision(false)
                    }
                })
                row.addView(TextView(context).apply {
                    text = "Allow once"
                    textSize = 13f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.WHITE)
                    setPadding(dp(16), dp(9), dp(16), dp(9))
                    background = roundedBg("#10B981", 12f)
                    setOnClickListener {
                        dismissConfirmPromptInternal()
                        onDecision(true)
                    }
                }, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = dp(10) })
                addView(row)
            }

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.CENTER
            }
            windowManager.addView(card, params)
            confirmCard = card
        }
    }

    fun dismissConfirmPrompt() {
        mainHandler.post { dismissConfirmPromptInternal() }
    }

    private fun dismissConfirmPromptInternal() {
        confirmCard?.let {
            try { windowManager.removeView(it) } catch (_: Exception) {}
        }
        confirmCard = null
    }

    fun drawShape(shape: GliderDrawOverlayView.Shape) {
        mainHandler.post { drawView?.addShape(shape) }
    }

    fun clearDrawings() {
        mainHandler.post { drawView?.clearAll() }
    }

    fun moveCursor(targetX: Int, targetY: Int, bubbleText: String? = null) {
        mainHandler.post {
            val view = cursorContainer ?: return@post
            val params = cursorParams ?: return@post
            if (!bubbleText.isNullOrBlank()) {
                cursorBubble?.text = bubbleText
                cursorBubble?.visibility = View.VISIBLE
            }
            activeAnimator?.cancel()
            val startX = params.x
            val startY = params.y
            val dur = cursorDurationMs.coerceIn(60L, 900L)
            activeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = dur
                interpolator = DecelerateInterpolator()
                addUpdateListener { anim ->
                    val f = anim.animatedValue as Float
                    params.x = (startX + (targetX - startX) * f).toInt()
                    params.y = (startY + (targetY - startY) * f).toInt()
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
            mainHandler.removeCallbacks(clearTranscriptRunnable)
            dismissConfirmPromptInternal()
            listOf(drawView, controlBar, inputBar, cursorContainer, transcriptCard).forEach { v ->
                v?.let { try { windowManager.removeView(it) } catch (_: Exception) {} }
            }
            drawView = null
            controlBar = null
            timerPill = null
            pauseButton = null
            muteButton = null
            inputBar = null
            inputParams = null
            inputField = null
            cursorContainer = null
            cursorBubble = null
            cursorParams = null
            transcriptCard = null
        }
    }

    private fun roundedBg(
        fillHex: String,
        radiusDp: Float,
        strokeColor: String? = null,
        strokeDp: Int = 0,
    ): GradientDrawable = GradientDrawable().apply {
        cornerRadius = dp(radiusDp.toInt()).toFloat()
        setColor(Color.parseColor(fillHex))
        if (strokeColor != null && strokeDp > 0) {
            setStroke(dp(strokeDp), Color.parseColor(strokeColor))
        }
    }

    private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).toInt()
}
