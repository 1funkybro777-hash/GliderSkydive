package com.glider.agent

import android.graphics.PointF
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Generates mathematically accurate, smooth point sequences and multi-stroke
 * paths for geometric & expressive shapes in pixel coordinates.
 *
 * Shared by both [GliderAccessibilityService] (real finger drawing inside
 * Paint/Sketch/Instagram apps) and [GliderDrawOverlayView] (on-screen visual
 * annotations), so circles, ovals, hearts, stars, and faces come out crisp
 * and genuinely round instead of jagged LLM-approximated polygons.
 */
object GliderShapeMath {

    /**
     * Returns one or more strokes (each stroke is a list of pixel [PointF]).
     * Multi-stroke shapes (smiley, sun, flower, cross, arrow) lift the finger
     * between strokes when drawn via AccessibilityService.
     */
    fun generateStrokes(
        shapeName: String,
        cx: Float,
        cy: Float,
        radiusX: Float,
        radiusY: Float = radiusX,
    ): List<List<PointF>> {
        val rx = maxOf(12f, radiusX)
        val ry = maxOf(12f, radiusY)
        return when (shapeName.lowercase().trim()) {
            "circle" -> listOf(ellipse(cx, cy, minOf(rx, ry), minOf(rx, ry), segments = 64))
            "oval", "ellipse" -> listOf(ellipse(cx, cy, rx, ry, segments = 64))
            "square" -> {
                val r = minOf(rx, ry)
                listOf(rectangle(cx - r, cy - r, cx + r, cy + r))
            }
            "rect", "rectangle", "box" -> listOf(rectangle(cx - rx, cy - ry, cx + rx, cy + ry))
            "triangle" -> listOf(polygon(cx, cy, rx, ry, sides = 3, startAngle = -PI / 2.0))
            "diamond", "rhombus" -> listOf(polygon(cx, cy, rx, ry, sides = 4, startAngle = -PI / 2.0))
            "pentagon" -> listOf(polygon(cx, cy, rx, ry, sides = 5, startAngle = -PI / 2.0))
            "hexagon" -> listOf(polygon(cx, cy, rx, ry, sides = 6, startAngle = -PI / 2.0))
            "star" -> listOf(star(cx, cy, rx, ry, points = 5))
            "heart" -> listOf(heart(cx, cy, rx, ry, segments = 72))
            "spiral" -> listOf(spiral(cx, cy, minOf(rx, ry), turns = 3.0, segments = 80))
            "wave" -> listOf(wave(cx - rx, cx + rx, cy, amplitude = ry * 0.65f, cycles = 2.0, segments = 56))
            "zigzag" -> listOf(zigzag(cx - rx, cx + rx, cy, amplitude = ry * 0.65f, peaks = 4))
            "checkmark", "tick", "check" -> listOf(
                listOf(
                    PointF(cx - rx * 0.75f, cy + ry * 0.05f),
                    PointF(cx - rx * 0.18f, cy + ry * 0.65f),
                    PointF(cx + rx * 0.8f, cy - ry * 0.62f),
                )
            )
            "cross", "x" -> listOf(
                listOf(PointF(cx - rx * 0.7f, cy - ry * 0.7f), PointF(cx + rx * 0.7f, cy + ry * 0.7f)),
                listOf(PointF(cx + rx * 0.7f, cy - ry * 0.7f), PointF(cx - rx * 0.7f, cy + ry * 0.7f)),
            )
            "plus" -> listOf(
                listOf(PointF(cx - rx * 0.75f, cy), PointF(cx + rx * 0.75f, cy)),
                listOf(PointF(cx, cy - ry * 0.75f), PointF(cx, cy + ry * 0.75f)),
            )
            "smiley", "smile", "face" -> smiley(cx, cy, minOf(rx, ry))
            "sun" -> sun(cx, cy, minOf(rx, ry))
            "flower" -> flower(cx, cy, minOf(rx, ry))
            "arrow" -> arrow(cx - rx, cy, cx + rx, cy, minOf(rx, ry) * 0.45f)
            "line" -> listOf(listOf(PointF(cx - rx, cy), PointF(cx + rx, cy)))
            else -> listOf(ellipse(cx, cy, minOf(rx, ry), minOf(rx, ry), segments = 64))
        }
    }

    fun ellipse(
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float,
        segments: Int = 64,
        startDeg: Double = 0.0,
        sweepDeg: Double = 360.0,
    ): List<PointF> {
        val pts = ArrayList<PointF>(segments + 1)
        val startRad = Math.toRadians(startDeg)
        val sweepRad = Math.toRadians(sweepDeg)
        for (i in 0..segments) {
            val angle = startRad + sweepRad * (i.toDouble() / segments)
            pts.add(PointF((cx + rx * cos(angle)).toFloat(), (cy + ry * sin(angle)).toFloat()))
        }
        return pts
    }

    fun rectangle(left: Float, top: Float, right: Float, bottom: Float): List<PointF> = listOf(
        PointF(left, top),
        PointF(right, top),
        PointF(right, bottom),
        PointF(left, bottom),
        PointF(left, top),
    )

    fun polygon(
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float,
        sides: Int,
        startAngle: Double = -PI / 2.0,
    ): List<PointF> {
        val pts = ArrayList<PointF>(sides + 1)
        for (i in 0..sides) {
            val angle = startAngle + 2.0 * PI * (i.toDouble() / sides)
            pts.add(PointF((cx + rx * cos(angle)).toFloat(), (cy + ry * sin(angle)).toFloat()))
        }
        return pts
    }

    fun star(cx: Float, cy: Float, rx: Float, ry: Float, points: Int = 5): List<PointF> {
        val total = points * 2
        val pts = ArrayList<PointF>(total + 1)
        val innerScale = 0.42
        for (i in 0..total) {
            val scale = if (i % 2 == 0) 1.0 else innerScale
            val angle = -PI / 2.0 + 2.0 * PI * (i.toDouble() / total)
            pts.add(
                PointF(
                    (cx + rx * scale * cos(angle)).toFloat(),
                    (cy + ry * scale * sin(angle)).toFloat()
                )
            )
        }
        return pts
    }

    /** Parametric smooth heart curve scaled to (rx, ry). */
    fun heart(cx: Float, cy: Float, rx: Float, ry: Float, segments: Int = 72): List<PointF> {
        val pts = ArrayList<PointF>(segments + 1)
        for (i in 0..segments) {
            val t = 2.0 * PI * (i.toDouble() / segments)
            val hx = 16.0 * sin(t) * sin(t) * sin(t)
            val hy = -(13.0 * cos(t) - 5.0 * cos(2.0 * t) - 2.0 * cos(3.0 * t) - cos(4.0 * t))
            // Normalize roughly from [-16,16] x [-17,13]
            pts.add(
                PointF(
                    (cx + (hx / 16.0) * rx).toFloat(),
                    (cy + (hy / 16.0) * ry).toFloat()
                )
            )
        }
        return pts
    }

    fun spiral(cx: Float, cy: Float, maxR: Float, turns: Double = 3.0, segments: Int = 80): List<PointF> {
        val pts = ArrayList<PointF>(segments + 1)
        for (i in 0..segments) {
            val frac = i.toDouble() / segments
            val angle = frac * turns * 2.0 * PI
            val r = maxR * frac
            pts.add(PointF((cx + r * cos(angle)).toFloat(), (cy + r * sin(angle)).toFloat()))
        }
        return pts
    }

    fun wave(
        xStart: Float,
        xEnd: Float,
        cy: Float,
        amplitude: Float,
        cycles: Double = 2.0,
        segments: Int = 56,
    ): List<PointF> {
        val pts = ArrayList<PointF>(segments + 1)
        for (i in 0..segments) {
            val f = i.toDouble() / segments
            val x = xStart + (xEnd - xStart) * f
            val y = cy + amplitude * sin(f * cycles * 2.0 * PI)
            pts.add(PointF(x.toFloat(), y.toFloat()))
        }
        return pts
    }

    fun zigzag(xStart: Float, xEnd: Float, cy: Float, amplitude: Float, peaks: Int = 4): List<PointF> {
        val count = peaks * 2
        val pts = ArrayList<PointF>(count + 1)
        for (i in 0..count) {
            val f = i.toDouble() / count
            val x = xStart + (xEnd - xStart) * f
            val y = when {
                i == 0 || i == count -> cy
                i % 2 == 1 -> cy - amplitude
                else -> cy + amplitude
            }
            pts.add(PointF(x.toFloat(), y))
        }
        return pts
    }

    private fun smiley(cx: Float, cy: Float, r: Float): List<List<PointF>> {
        val face = ellipse(cx, cy, r, r, segments = 64)
        val eyeR = maxOf(6f, r * 0.11f)
        val leftEye = ellipse(cx - r * 0.34f, cy - r * 0.25f, eyeR, eyeR, segments = 16)
        val rightEye = ellipse(cx + r * 0.34f, cy - r * 0.25f, eyeR, eyeR, segments = 16)
        val smile = ellipse(cx, cy + r * 0.05f, r * 0.56f, r * 0.45f, segments = 28, startDeg = 25.0, sweepDeg = 130.0)
        return listOf(face, leftEye, rightEye, smile)
    }

    private fun sun(cx: Float, cy: Float, r: Float): List<List<PointF>> {
        val strokes = mutableListOf<List<PointF>>()
        val coreR = r * 0.48f
        strokes.add(ellipse(cx, cy, coreR, coreR, segments = 48))
        val rays = 8
        for (i in 0 until rays) {
            val angle = 2.0 * PI * i / rays
            val r1 = r * 0.62f
            val r2 = r * 0.98f
            strokes.add(
                listOf(
                    PointF((cx + r1 * cos(angle)).toFloat(), (cy + r1 * sin(angle)).toFloat()),
                    PointF((cx + r2 * cos(angle)).toFloat(), (cy + r2 * sin(angle)).toFloat()),
                )
            )
        }
        return strokes
    }

    private fun flower(cx: Float, cy: Float, r: Float): List<List<PointF>> {
        val strokes = mutableListOf<List<PointF>>()
        val petals = 6
        val petalDist = r * 0.52f
        val petalR = r * 0.32f
        for (i in 0 until petals) {
            val angle = 2.0 * PI * i / petals
            val px = (cx + petalDist * cos(angle)).toFloat()
            val py = (cy + petalDist * sin(angle)).toFloat()
            strokes.add(ellipse(px, py, petalR, petalR, segments = 24))
        }
        strokes.add(ellipse(cx, cy, r * 0.22f, r * 0.22f, segments = 24))
        return strokes
    }

    private fun arrow(x1: Float, y1: Float, x2: Float, y2: Float, headLen: Float): List<List<PointF>> {
        val angle = kotlin.math.atan2((y2 - y1).toDouble(), (x2 - x1).toDouble())
        val wing = Math.toRadians(30.0)
        val ax = (x2 - headLen * cos(angle - wing)).toFloat()
        val ay = (y2 - headLen * sin(angle - wing)).toFloat()
        val bx = (x2 - headLen * cos(angle + wing)).toFloat()
        val by = (y2 - headLen * sin(angle + wing)).toFloat()
        return listOf(
            listOf(PointF(x1, y1), PointF(x2, y2)),
            listOf(PointF(ax, ay), PointF(x2, y2), PointF(bx, by)),
        )
    }
}
