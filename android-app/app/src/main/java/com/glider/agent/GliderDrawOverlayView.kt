package com.glider.agent

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.view.View
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Full-screen transparent, non-touch-blocking Canvas overlay that lets Glider
 * draw circles, boxes, arrows, freehand paths, and callout text over ANY app.
 */
class GliderDrawOverlayView(context: Context) : View(context) {

    sealed class Shape {
        abstract val color: Int
        abstract val strokeWidth: Float
        abstract val label: String?

        data class Circle(
            val cx: Float,
            val cy: Float,
            val radius: Float,
            override val color: Int,
            override val strokeWidth: Float,
            override val label: String?,
        ) : Shape()

        data class Rect(
            val left: Float,
            val top: Float,
            val right: Float,
            val bottom: Float,
            override val color: Int,
            override val strokeWidth: Float,
            override val label: String?,
        ) : Shape()

        data class Arrow(
            val x1: Float,
            val y1: Float,
            val x2: Float,
            val y2: Float,
            override val color: Int,
            override val strokeWidth: Float,
            override val label: String?,
        ) : Shape()

        data class FreePath(
            val points: List<PointF>,
            override val color: Int,
            override val strokeWidth: Float,
            override val label: String?,
        ) : Shape()

        data class Callout(
            val x: Float,
            val y: Float,
            override val color: Int,
            override val strokeWidth: Float,
            override val label: String,
        ) : Shape()
    }

    private val shapes = mutableListOf<Shape>()

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 36f
        isFakeBoldText = true
    }

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#D90B0F15")
    }

    fun addShape(shape: Shape) {
        synchronized(shapes) {
            shapes.add(shape)
            // Keep overlay uncluttered
            if (shapes.size > 40) shapes.removeAt(0)
        }
        postInvalidate()
    }

    fun clearAll() {
        synchronized(shapes) { shapes.clear() }
        postInvalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val snapshot = synchronized(shapes) { shapes.toList() }
        for (shape in snapshot) {
            strokePaint.color = shape.color
            strokePaint.strokeWidth = shape.strokeWidth
            when (shape) {
                is Shape.Circle -> {
                    fillPaint.color = Color.argb(
                        38,
                        Color.red(shape.color),
                        Color.green(shape.color),
                        Color.blue(shape.color)
                    )
                    canvas.drawCircle(shape.cx, shape.cy, shape.radius, fillPaint)
                    canvas.drawCircle(shape.cx, shape.cy, shape.radius, strokePaint)
                    shape.label?.takeIf { it.isNotBlank() }?.let {
                        drawBadge(canvas, shape.cx - shape.radius, shape.cy - shape.radius - 16f, it, shape.color)
                    }
                }
                is Shape.Rect -> {
                    val rect = RectF(shape.left, shape.top, shape.right, shape.bottom)
                    fillPaint.color = Color.argb(
                        30,
                        Color.red(shape.color),
                        Color.green(shape.color),
                        Color.blue(shape.color)
                    )
                    canvas.drawRoundRect(rect, 20f, 20f, fillPaint)
                    canvas.drawRoundRect(rect, 20f, 20f, strokePaint)
                    shape.label?.takeIf { it.isNotBlank() }?.let {
                        drawBadge(canvas, shape.left, shape.top - 16f, it, shape.color)
                    }
                }
                is Shape.Arrow -> {
                    canvas.drawLine(shape.x1, shape.y1, shape.x2, shape.y2, strokePaint)
                    val angle = atan2((shape.y2 - shape.y1).toDouble(), (shape.x2 - shape.x1).toDouble())
                    val headLen = maxOf(28f, shape.strokeWidth * 4.2f)
                    val wing = Math.toRadians(28.0)
                    val ax = (shape.x2 - headLen * cos(angle - wing)).toFloat()
                    val ay = (shape.y2 - headLen * sin(angle - wing)).toFloat()
                    val bx = (shape.x2 - headLen * cos(angle + wing)).toFloat()
                    val by = (shape.y2 - headLen * sin(angle + wing)).toFloat()
                    val head = Path().apply {
                        moveTo(shape.x2, shape.y2)
                        lineTo(ax, ay)
                        lineTo(bx, by)
                        close()
                    }
                    fillPaint.color = shape.color
                    canvas.drawPath(head, fillPaint)
                    shape.label?.takeIf { it.isNotBlank() }?.let {
                        drawBadge(canvas, (shape.x1 + shape.x2) / 2f, (shape.y1 + shape.y2) / 2f - 18f, it, shape.color)
                    }
                }
                is Shape.FreePath -> {
                    if (shape.points.size >= 2) {
                        val path = Path().apply {
                            moveTo(shape.points[0].x, shape.points[0].y)
                            for (i in 1 until shape.points.size) {
                                lineTo(shape.points[i].x, shape.points[i].y)
                            }
                        }
                        canvas.drawPath(path, strokePaint)
                        shape.label?.takeIf { it.isNotBlank() }?.let {
                            drawBadge(canvas, shape.points.first().x, shape.points.first().y - 16f, it, shape.color)
                        }
                    }
                }
                is Shape.Callout -> {
                    drawBadge(canvas, shape.x, shape.y, shape.label, shape.color)
                }
            }
        }
    }

    private fun drawBadge(canvas: Canvas, x: Float, y: Float, text: String, accentColor: Int) {
        val padH = 18f
        val padV = 10f
        val tw = textPaint.measureText(text)
        val fm = textPaint.fontMetrics
        val th = fm.descent - fm.ascent
        val maxLeft = maxOf(8f, width - tw - padH * 2f - 8f)
        val left = x.coerceIn(8f, maxLeft)
        val bottom = y.coerceIn(th + padV * 2f + 8f, maxOf(th + padV * 2f + 8f, height - 8f))
        val top = bottom - th - padV * 2f
        val rect = RectF(left, top, left + tw + padH * 2f, bottom)

        canvas.drawRoundRect(rect, 18f, 18f, bgPaint)
        strokePaint.color = accentColor
        strokePaint.strokeWidth = 3f
        canvas.drawRoundRect(rect, 18f, 18f, strokePaint)
        canvas.drawText(text, left + padH, top + padV - fm.ascent, textPaint)
    }

    companion object {
        fun parseColorOrDefault(raw: String?, fallback: Int = Color.parseColor("#FF5252")): Int {
            if (raw.isNullOrBlank()) return fallback
            return try {
                Color.parseColor(raw.trim())
            } catch (_: Exception) {
                when (raw.lowercase().trim()) {
                    "red" -> Color.parseColor("#FF453A")
                    "blue" -> Color.parseColor("#3B82F6")
                    "indigo" -> Color.parseColor("#6366F1")
                    "green" -> Color.parseColor("#10B981")
                    "yellow" -> Color.parseColor("#FACC15")
                    "orange" -> Color.parseColor("#FB923C")
                    "purple" -> Color.parseColor("#A855F7")
                    "pink" -> Color.parseColor("#EC4899")
                    "white" -> Color.WHITE
                    "cyan" -> Color.parseColor("#06B6D4")
                    else -> fallback
                }
            }
        }
    }
}
