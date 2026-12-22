package com.glider.agent

import android.graphics.PointF
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Generates mathematically accurate, smooth point sequences and multi-stroke
 * paths for geometric & complex scene drawings in pixel coordinates.
 *
 * Shared by both [GliderAccessibilityService] (real finger drawing inside
 * Paint/Sketch/Instagram apps) and [GliderDrawOverlayView] (on-screen visual
 * annotations).
 */
object GliderShapeMath {

    private val BUILT_IN_NAMES = setOf(
        "circle", "oval", "ellipse", "square", "rect", "rectangle", "box",
        "triangle", "diamond", "rhombus", "pentagon", "hexagon", "star", "heart",
        "spiral", "wave", "zigzag", "checkmark", "tick", "check", "cross", "x",
        "plus", "smiley", "smile", "face", "sun", "flower", "arrow", "line",
        "house", "home", "tree", "car", "cat", "fish", "stickman", "person",
        "rocket", "mountain", "scenery", "landscape", "butterfly", "umbrella",
        "cloud", "moon", "crescent"
    )

    fun hasBuiltIn(shapeName: String): Boolean = shapeName.lowercase().trim() in BUILT_IN_NAMES

    fun generateStrokes(
        shapeName: String,
        cx: Float,
        cy: Float,
        radiusX: Float,
        radiusY: Float = radiusX,
    ): List<List<PointF>> {
        val rx = maxOf(14f, radiusX)
        val ry = maxOf(14f, radiusY)
        val r = minOf(rx, ry)
        return when (shapeName.lowercase().trim()) {
            "circle" -> listOf(ellipse(cx, cy, r, r, segments = 64))
            "oval", "ellipse" -> listOf(ellipse(cx, cy, rx, ry, segments = 64))
            "square" -> listOf(rectangle(cx - r, cy - r, cx + r, cy + r))
            "rect", "rectangle", "box" -> listOf(rectangle(cx - rx, cy - ry, cx + rx, cy + ry))
            "triangle" -> listOf(polygon(cx, cy, rx, ry, sides = 3, startAngle = -PI / 2.0))
            "diamond", "rhombus" -> listOf(polygon(cx, cy, rx, ry, sides = 4, startAngle = -PI / 2.0))
            "pentagon" -> listOf(polygon(cx, cy, rx, ry, sides = 5, startAngle = -PI / 2.0))
            "hexagon" -> listOf(polygon(cx, cy, rx, ry, sides = 6, startAngle = -PI / 2.0))
            "star" -> listOf(star(cx, cy, rx, ry, points = 5))
            "heart" -> listOf(heart(cx, cy, rx, ry, segments = 72))
            "spiral" -> listOf(spiral(cx, cy, r, turns = 3.0, segments = 80))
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
            "smiley", "smile", "face" -> smiley(cx, cy, r)
            "sun" -> sun(cx, cy, r)
            "flower" -> flower(cx, cy, r)
            "arrow" -> arrow(cx - rx, cy, cx + rx, cy, r * 0.45f)
            "line" -> listOf(listOf(PointF(cx - rx, cy), PointF(cx + rx, cy)))
            "house", "home" -> house(cx, cy, r)
            "tree" -> tree(cx, cy, r)
            "car" -> car(cx, cy, rx, ry)
            "cat" -> cat(cx, cy, r)
            "fish" -> fish(cx, cy, rx, ry)
            "stickman", "person" -> stickman(cx, cy, r)
            "rocket" -> rocket(cx, cy, r)
            "mountain", "scenery", "landscape" -> scenery(cx, cy, rx, ry)
            "butterfly" -> butterfly(cx, cy, r)
            "umbrella" -> umbrella(cx, cy, r)
            "cloud" -> cloud(cx, cy, rx, ry)
            "moon", "crescent" -> moon(cx, cy, r)
            else -> listOf(ellipse(cx, cy, r, r, segments = 64))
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
            pts.add(PointF((cx + rx * scale * cos(angle)).toFloat(), (cy + ry * scale * sin(angle)).toFloat()))
        }
        return pts
    }

    fun heart(cx: Float, cy: Float, rx: Float, ry: Float, segments: Int = 72): List<PointF> {
        val pts = ArrayList<PointF>(segments + 1)
        for (i in 0..segments) {
            val t = 2.0 * PI * (i.toDouble() / segments)
            val hx = 16.0 * sin(t) * sin(t) * sin(t)
            val hy = -(13.0 * cos(t) - 5.0 * cos(2.0 * t) - 2.0 * cos(3.0 * t) - cos(4.0 * t))
            pts.add(PointF((cx + (hx / 16.0) * rx).toFloat(), (cy + (hy / 16.0) * ry).toFloat()))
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

    fun wave(xStart: Float, xEnd: Float, cy: Float, amplitude: Float, cycles: Double = 2.0, segments: Int = 56): List<PointF> {
        val pts = ArrayList<PointF>(segments + 1)
        for (i in 0..segments) {
            val f = i.toDouble() / segments
            pts.add(PointF((xStart + (xEnd - xStart) * f).toFloat(), (cy + amplitude * sin(f * cycles * 2.0 * PI)).toFloat()))
        }
        return pts
    }

    fun zigzag(xStart: Float, xEnd: Float, cy: Float, amplitude: Float, peaks: Int = 4): List<PointF> {
        val count = peaks * 2
        val pts = ArrayList<PointF>(count + 1)
        for (i in 0..count) {
            val f = i.toDouble() / count
            val y = when {
                i == 0 || i == count -> cy
                i % 2 == 1 -> cy - amplitude
                else -> cy + amplitude
            }
            pts.add(PointF((xStart + (xEnd - xStart) * f).toFloat(), y))
        }
        return pts
    }

    private fun smiley(cx: Float, cy: Float, r: Float): List<List<PointF>> {
        val face = ellipse(cx, cy, r, r, segments = 64)
        val eyeR = maxOf(6f, r * 0.11f)
        return listOf(
            face,
            ellipse(cx - r * 0.34f, cy - r * 0.25f, eyeR, eyeR, segments = 16),
            ellipse(cx + r * 0.34f, cy - r * 0.25f, eyeR, eyeR, segments = 16),
            ellipse(cx, cy + r * 0.05f, r * 0.56f, r * 0.45f, segments = 28, startDeg = 25.0, sweepDeg = 130.0)
        )
    }

    private fun sun(cx: Float, cy: Float, r: Float): List<List<PointF>> {
        val strokes = mutableListOf(ellipse(cx, cy, r * 0.48f, r * 0.48f, segments = 48))
        for (i in 0 until 8) {
            val angle = 2.0 * PI * i / 8
            strokes.add(
                listOf(
                    PointF((cx + r * 0.62f * cos(angle)).toFloat(), (cy + r * 0.62f * sin(angle)).toFloat()),
                    PointF((cx + r * 0.98f * cos(angle)).toFloat(), (cy + r * 0.98f * sin(angle)).toFloat()),
                )
            )
        }
        return strokes
    }

    private fun flower(cx: Float, cy: Float, r: Float): List<List<PointF>> {
        val strokes = mutableListOf<List<PointF>>()
        for (i in 0 until 6) {
            val angle = 2.0 * PI * i / 6
            strokes.add(ellipse((cx + r * 0.52f * cos(angle)).toFloat(), (cy + r * 0.52f * sin(angle)).toFloat(), r * 0.32f, r * 0.32f, segments = 24))
        }
        strokes.add(ellipse(cx, cy, r * 0.22f, r * 0.22f, segments = 24))
        return strokes
    }

    private fun arrow(x1: Float, y1: Float, x2: Float, y2: Float, headLen: Float): List<List<PointF>> {
        val angle = atan2((y2 - y1).toDouble(), (x2 - x1).toDouble())
        val wing = Math.toRadians(30.0)
        return listOf(
            listOf(PointF(x1, y1), PointF(x2, y2)),
            listOf(
                PointF((x2 - headLen * cos(angle - wing)).toFloat(), (y2 - headLen * sin(angle - wing)).toFloat()),
                PointF(x2, y2),
                PointF((x2 - headLen * cos(angle + wing)).toFloat(), (y2 - headLen * sin(angle + wing)).toFloat()),
            )
        )
    }

    private fun house(cx: Float, cy: Float, r: Float): List<List<PointF>> = listOf(
        // Walls
        rectangle(cx - r * 0.72f, cy - r * 0.08f, cx + r * 0.72f, cy + r * 0.85f),
        // Pitched roof
        listOf(
            PointF(cx - r * 0.90f, cy - r * 0.05f),
            PointF(cx, cy - r * 0.88f),
            PointF(cx + r * 0.90f, cy - r * 0.05f),
        ),
        // Chimney
        listOf(
            PointF(cx + r * 0.38f, cy - r * 0.52f),
            PointF(cx + r * 0.38f, cy - r * 0.85f),
            PointF(cx + r * 0.58f, cy - r * 0.85f),
            PointF(cx + r * 0.58f, cy - r * 0.34f),
        ),
        // Door
        rectangle(cx - r * 0.16f, cy + r * 0.28f, cx + r * 0.16f, cy + r * 0.85f),
        // Left window + cross panes
        rectangle(cx - r * 0.58f, cy + r * 0.12f, cx - r * 0.28f, cy + r * 0.42f),
        listOf(PointF(cx - r * 0.43f, cy + r * 0.12f), PointF(cx - r * 0.43f, cy + r * 0.42f)),
        listOf(PointF(cx - r * 0.58f, cy + r * 0.27f), PointF(cx - r * 0.28f, cy + r * 0.27f)),
        // Right window + cross panes
        rectangle(cx + r * 0.28f, cy + r * 0.12f, cx + r * 0.58f, cy + r * 0.42f),
        listOf(PointF(cx + r * 0.43f, cy + r * 0.12f), PointF(cx + r * 0.43f, cy + r * 0.42f)),
        listOf(PointF(cx + r * 0.28f, cy + r * 0.27f), PointF(cx + r * 0.58f, cy + r * 0.27f)),
    )

    private fun tree(cx: Float, cy: Float, r: Float): List<List<PointF>> = listOf(
        // Trunk
        listOf(PointF(cx - r * 0.14f, cy + r * 0.90f), PointF(cx - r * 0.10f, cy + r * 0.12f)),
        listOf(PointF(cx + r * 0.14f, cy + r * 0.90f), PointF(cx + r * 0.10f, cy + r * 0.12f)),
        // Canopy puffs
        ellipse(cx, cy - r * 0.36f, r * 0.42f, r * 0.40f, segments = 32),
        ellipse(cx - r * 0.38f, cy - r * 0.05f, r * 0.34f, r * 0.32f, segments = 28),
        ellipse(cx + r * 0.38f, cy - r * 0.05f, r * 0.34f, r * 0.32f, segments = 28),
    )

    private fun car(cx: Float, cy: Float, rx: Float, ry: Float): List<List<PointF>> {
        val w = rx
        val h = ry * 0.72f
        val wheelR = minOf(rx, ry) * 0.24f
        val wheelY = cy + h * 0.42f
        return listOf(
            // Lower body
            listOf(
                PointF(cx - w * 0.92f, wheelY),
                PointF(cx - w * 0.92f, cy - h * 0.08f),
                PointF(cx - w * 0.62f, cy - h * 0.16f),
                PointF(cx - w * 0.35f, cy - h * 0.72f),
                PointF(cx + w * 0.38f, cy - h * 0.72f),
                PointF(cx + w * 0.66f, cy - h * 0.16f),
                PointF(cx + w * 0.94f, cy - h * 0.04f),
                PointF(cx + w * 0.94f, wheelY),
                PointF(cx - w * 0.92f, wheelY),
            ),
            // Window divider
            listOf(PointF(cx, cy - h * 0.70f), PointF(cx, cy - h * 0.14f)),
            // Wheels
            ellipse(cx - w * 0.50f, wheelY, wheelR, wheelR, segments = 32),
            ellipse(cx + w * 0.50f, wheelY, wheelR, wheelR, segments = 32),
        )
    }

    private fun cat(cx: Float, cy: Float, r: Float): List<List<PointF>> {
        val headY = cy - r * 0.26f
        val hr = r * 0.42f
        return listOf(
            // Head
            ellipse(cx, headY, hr, hr * 0.90f, segments = 48),
            // Ears
            listOf(
                PointF(cx - hr * 0.78f, headY - hr * 0.45f),
                PointF(cx - hr * 0.55f, headY - hr * 1.40f),
                PointF(cx - hr * 0.12f, headY - hr * 0.85f),
            ),
            listOf(
                PointF(cx + hr * 0.78f, headY - hr * 0.45f),
                PointF(cx + hr * 0.55f, headY - hr * 1.40f),
                PointF(cx + hr * 0.12f, headY - hr * 0.85f),
            ),
            // Eyes
            ellipse(cx - hr * 0.35f, headY - hr * 0.10f, hr * 0.11f, hr * 0.11f, segments = 14),
            ellipse(cx + hr * 0.35f, headY - hr * 0.10f, hr * 0.11f, hr * 0.11f, segments = 14),
            // Whiskers
            listOf(PointF(cx - hr * 0.48f, headY + hr * 0.18f), PointF(cx - hr * 1.25f, headY + hr * 0.08f)),
            listOf(PointF(cx - hr * 0.48f, headY + hr * 0.30f), PointF(cx - hr * 1.22f, headY + hr * 0.42f)),
            listOf(PointF(cx + hr * 0.48f, headY + hr * 0.18f), PointF(cx + hr * 1.25f, headY + hr * 0.08f)),
            listOf(PointF(cx + hr * 0.48f, headY + hr * 0.30f), PointF(cx + hr * 1.22f, headY + hr * 0.42f)),
            // Smile
            ellipse(cx, headY + hr * 0.20f, hr * 0.28f, hr * 0.20f, segments = 16, startDeg = 20.0, sweepDeg = 140.0),
            // Body
            ellipse(cx, cy + r * 0.46f, r * 0.44f, r * 0.44f, segments = 40),
            // Curved tail
            listOf(
                PointF(cx + r * 0.42f, cy + r * 0.72f),
                PointF(cx + r * 0.85f, cy + r * 0.65f),
                PointF(cx + r * 0.92f, cy + r * 0.28f),
                PointF(cx + r * 0.76f, cy + r * 0.12f),
            ),
        )
    }

    private fun fish(cx: Float, cy: Float, rx: Float, ry: Float): List<List<PointF>> = listOf(
        // Body
        ellipse(cx - rx * 0.12f, cy, rx * 0.68f, ry * 0.45f, segments = 48),
        // Tail fin
        listOf(
            PointF(cx + rx * 0.54f, cy),
            PointF(cx + rx * 0.96f, cy - ry * 0.42f),
            PointF(cx + rx * 0.88f, cy),
            PointF(cx + rx * 0.96f, cy + ry * 0.42f),
            PointF(cx + rx * 0.54f, cy),
        ),
        // Eye
        ellipse(cx - rx * 0.50f, cy - ry * 0.10f, minOf(rx, ry) * 0.08f, minOf(rx, ry) * 0.08f, segments = 14),
    )

    private fun stickman(cx: Float, cy: Float, r: Float): List<List<PointF>> = listOf(
        // Head
        ellipse(cx, cy - r * 0.58f, r * 0.28f, r * 0.28f, segments = 32),
        // Smile
        ellipse(cx, cy - r * 0.54f, r * 0.14f, r * 0.11f, segments = 14, startDeg = 25.0, sweepDeg = 130.0),
        // Body
        listOf(PointF(cx, cy - r * 0.30f), PointF(cx, cy + r * 0.35f)),
        // Arms
        listOf(PointF(cx - r * 0.48f, cy - r * 0.05f), PointF(cx, cy - r * 0.18f), PointF(cx + r * 0.48f, cy - r * 0.05f)),
        // Legs
        listOf(PointF(cx - r * 0.36f, cy + r * 0.92f), PointF(cx, cy + r * 0.35f), PointF(cx + r * 0.36f, cy + r * 0.92f)),
    )

    private fun rocket(cx: Float, cy: Float, r: Float): List<List<PointF>> = listOf(
        // Fuselage + nose cone
        listOf(
            PointF(cx, cy - r * 0.95f),
            PointF(cx + r * 0.30f, cy - r * 0.40f),
            PointF(cx + r * 0.30f, cy + r * 0.42f),
            PointF(cx - r * 0.30f, cy + r * 0.42f),
            PointF(cx - r * 0.30f, cy - r * 0.40f),
            PointF(cx, cy - r * 0.95f),
        ),
        // Fins
        listOf(PointF(cx - r * 0.30f, cy + r * 0.10f), PointF(cx - r * 0.62f, cy + r * 0.56f), PointF(cx - r * 0.30f, cy + r * 0.42f)),
        listOf(PointF(cx + r * 0.30f, cy + r * 0.10f), PointF(cx + r * 0.62f, cy + r * 0.56f), PointF(cx + r * 0.30f, cy + r * 0.42f)),
        // Window
        ellipse(cx, cy - r * 0.12f, r * 0.14f, r * 0.14f, segments = 24),
        // Exhaust flame
        listOf(PointF(cx - r * 0.18f, cy + r * 0.42f), PointF(cx, cy + r * 0.92f), PointF(cx + r * 0.18f, cy + r * 0.42f)),
    )

    private fun scenery(cx: Float, cy: Float, rx: Float, ry: Float): List<List<PointF>> {
        val strokes = mutableListOf<List<PointF>>()
        // Mountains
        strokes.add(
            listOf(
                PointF(cx - rx * 0.95f, cy + ry * 0.42f),
                PointF(cx - rx * 0.35f, cy - ry * 0.48f),
                PointF(cx + rx * 0.15f, cy + ry * 0.42f),
                PointF(cx + rx * 0.52f, cy - ry * 0.25f),
                PointF(cx + rx * 0.95f, cy + ry * 0.42f),
            )
        )
        // Sun peeking above mountains
        strokes.add(ellipse(cx + rx * 0.16f, cy - ry * 0.62f, minOf(rx, ry) * 0.18f, minOf(rx, ry) * 0.18f, segments = 28))
        // Flying birds
        strokes.add(listOf(PointF(cx - rx * 0.65f, cy - ry * 0.62f), PointF(cx - rx * 0.55f, cy - ry * 0.52f), PointF(cx - rx * 0.45f, cy - ry * 0.62f)))
        strokes.add(listOf(PointF(cx - rx * 0.32f, cy - ry * 0.72f), PointF(cx - rx * 0.24f, cy - ry * 0.64f), PointF(cx - rx * 0.16f, cy - ry * 0.72f)))
        // Wavy river/water below
        strokes.add(wave(cx - rx * 0.90f, cx + rx * 0.90f, cy + ry * 0.68f, ry * 0.09f, cycles = 3.0, segments = 36))
        return strokes
    }

    private fun butterfly(cx: Float, cy: Float, r: Float): List<List<PointF>> = listOf(
        // Body
        ellipse(cx, cy, r * 0.10f, r * 0.52f, segments = 24),
        // Upper wings
        ellipse(cx - r * 0.46f, cy - r * 0.22f, r * 0.44f, r * 0.34f, segments = 28),
        ellipse(cx + r * 0.46f, cy - r * 0.22f, r * 0.44f, r * 0.34f, segments = 28),
        // Lower wings
        ellipse(cx - r * 0.38f, cy + r * 0.30f, r * 0.32f, r * 0.26f, segments = 24),
        ellipse(cx + r * 0.38f, cy + r * 0.30f, r * 0.32f, r * 0.26f, segments = 24),
        // Antennae
        listOf(PointF(cx - r * 0.04f, cy - r * 0.50f), PointF(cx - r * 0.28f, cy - r * 0.85f)),
        listOf(PointF(cx + r * 0.04f, cy - r * 0.50f), PointF(cx + r * 0.28f, cy - r * 0.85f)),
    )

    private fun umbrella(cx: Float, cy: Float, r: Float): List<List<PointF>> = listOf(
        // Dome
        ellipse(cx, cy - r * 0.05f, r * 0.82f, r * 0.62f, segments = 36, startDeg = 180.0, sweepDeg = 180.0),
        // Bottom chord
        listOf(PointF(cx - r * 0.82f, cy - r * 0.05f), PointF(cx + r * 0.82f, cy - r * 0.05f)),
        // Handle shaft + hook
        listOf(PointF(cx, cy - r * 0.05f), PointF(cx, cy + r * 0.72f)),
        ellipse(cx - r * 0.14f, cy + r * 0.72f, r * 0.14f, r * 0.14f, segments = 16, startDeg = 0.0, sweepDeg = 180.0),
    )

    private fun cloud(cx: Float, cy: Float, rx: Float, ry: Float): List<List<PointF>> = listOf(
        ellipse(cx - rx * 0.42f, cy + ry * 0.05f, rx * 0.36f, ry * 0.34f, segments = 24, startDeg = 120.0, sweepDeg = 190.0),
        ellipse(cx, cy - ry * 0.18f, rx * 0.42f, ry * 0.38f, segments = 28, startDeg = 190.0, sweepDeg = 160.0),
        ellipse(cx + rx * 0.42f, cy + ry * 0.05f, rx * 0.36f, ry * 0.34f, segments = 24, startDeg = 230.0, sweepDeg = 190.0),
        listOf(PointF(cx - rx * 0.60f, cy + ry * 0.36f), PointF(cx + rx * 0.60f, cy + ry * 0.36f)),
    )

    private fun moon(cx: Float, cy: Float, r: Float): List<List<PointF>> = listOf(
        ellipse(cx, cy, r * 0.80f, r * 0.80f, segments = 36, startDeg = -60.0, sweepDeg = 300.0),
        ellipse(cx + r * 0.32f, cy - r * 0.08f, r * 0.62f, r * 0.66f, segments = 32, startDeg = 120.0, sweepDeg = 180.0),
    )
}
