package com.glider.agent

import android.graphics.PointF
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Lightweight Drawing Super-Plugin for Android (0 KB extra dependencies):
 * 1. Catmull-Rom cubic spline smoothing (makes AI vector sketches silky smooth)
 * 2. Single-line vector stroke font writer (writes text with finger strokes in Paint/Sketch apps)
 * 3. 20+ extra vector templates + mandala, spirograph, and flowchart generators.
 */
object GliderDrawingPlugin {

    private val EXTRA_NAMES = setOf(
        "bicycle", "bike", "cycle", "clock", "watch", "crown", "cake", "laptop",
        "phone", "mobile", "airplane", "plane", "boat", "ship", "robot", "lightning",
        "bolt", "music_note", "music", "note", "cup", "coffee", "mug", "globe",
        "earth", "key", "gift", "present", "trophy", "gem", "diamond_gem", "dog",
        "puppy", "bird", "leaf", "mandala", "spirograph", "flowchart", "diagram"
    )

    fun hasExtra(name: String): Boolean = name.lowercase().trim() in EXTRA_NAMES

    /** Smooths any polyline with Catmull-Rom splines while preserving endpoints. */
    fun smoothStroke(points: List<PointF>, samplesPerSeg: Int = 4): List<PointF> {
        if (points.size < 3) return points
        val out = ArrayList<PointF>(points.size * samplesPerSeg)
        out.add(points.first())
        val pts = ArrayList<PointF>(points.size + 2).apply {
            add(points.first())
            addAll(points)
            add(points.last())
        }
        for (i in 1 until pts.size - 2) {
            val p0 = pts[i - 1]
            val p1 = pts[i]
            val p2 = pts[i + 1]
            val p3 = pts[i + 2]
            for (s in 1..samplesPerSeg) {
                val t = s.toFloat() / samplesPerSeg
                val t2 = t * t
                val t3 = t2 * t
                val x = 0.5f * (
                    2f * p1.x +
                        (-p0.x + p2.x) * t +
                        (2f * p0.x - 5f * p1.x + 4f * p2.x - p3.x) * t2 +
                        (-p0.x + 3f * p1.x - 3f * p2.x + p3.x) * t3
                    )
                val y = 0.5f * (
                    2f * p1.y +
                        (-p0.y + p2.y) * t +
                        (2f * p0.y - 5f * p1.y + 4f * p2.y - p3.y) * t2 +
                        (-p0.y + 3f * p1.y - 3f * p2.y + p3.y) * t3
                    )
                out.add(PointF(x, y))
            }
        }
        return out
    }

    fun smoothStrokes(strokes: List<List<PointF>>, samplesPerSeg: Int = 4): List<List<PointF>> =
        strokes.map { if (it.size >= 3) smoothStroke(it, samplesPerSeg) else it }

    private fun p(x: Float, y: Float) = PointF(x, y)

    private fun ellipse(
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float,
        segments: Int = 40,
        startDeg: Double = 0.0,
        sweepDeg: Double = 360.0,
    ): List<PointF> = GliderShapeMath.ellipse(cx, cy, rx, ry, segments, startDeg, sweepDeg)

    private fun rect(l: Float, t: Float, r: Float, b: Float): List<PointF> =
        GliderShapeMath.rectangle(l, t, r, b)

    private fun arrow(x1: Float, y1: Float, x2: Float, y2: Float, head: Float): List<List<PointF>> {
        val ang = atan2((y2 - y1).toDouble(), (x2 - x1).toDouble())
        val a1 = ang + Math.toRadians(150.0)
        val a2 = ang - Math.toRadians(150.0)
        return listOf(
            listOf(p(x1, y1), p(x2, y2)),
            listOf(
                p((x2 + head * cos(a1)).toFloat(), (y2 + head * sin(a1)).toFloat()),
                p(x2, y2),
                p((x2 + head * cos(a2)).toFloat(), (y2 + head * sin(a2)).toFloat()),
            )
        )
    }

    fun generateExtra(name: String, cx: Float, cy: Float, rx: Float, ry: Float = rx): List<List<PointF>> {
        val r = minOf(maxOf(16f, rx), maxOf(16f, ry))
        return when (name.lowercase().trim()) {
            "bicycle", "bike", "cycle" -> {
                val wr = r * 0.36f
                val lx = cx - r * 0.62f
                val rxw = cx + r * 0.62f
                val wy = cy + r * 0.28f
                listOf(
                    ellipse(lx, wy, wr, wr, 36),
                    ellipse(rxw, wy, wr, wr, 36),
                    listOf(p(lx, wy), p(cx - r * 0.05f, wy), p(cx - r * 0.28f, cy - r * 0.22f), p(lx, wy)),
                    listOf(p(cx - r * 0.05f, wy), p(cx + r * 0.36f, cy - r * 0.22f), p(cx - r * 0.28f, cy - r * 0.22f)),
                    listOf(p(rxw, wy), p(cx + r * 0.32f, cy - r * 0.42f), p(cx + r * 0.52f, cy - r * 0.45f)),
                    listOf(p(cx - r * 0.38f, cy - r * 0.26f), p(cx - r * 0.16f, cy - r * 0.26f)),
                )
            }
            "clock", "watch" -> {
                val s = mutableListOf(ellipse(cx, cy, r * 0.9f, r * 0.9f, 56))
                for (i in 0 until 12) {
                    val a = Math.toRadians(i * 30.0 - 90.0)
                    s.add(
                        listOf(
                            p((cx + r * 0.72f * cos(a)).toFloat(), (cy + r * 0.72f * sin(a)).toFloat()),
                            p((cx + r * 0.86f * cos(a)).toFloat(), (cy + r * 0.86f * sin(a)).toFloat()),
                        )
                    )
                }
                s.add(listOf(p(cx, cy), p(cx, cy - r * 0.58f)))
                s.add(listOf(p(cx, cy), p(cx + r * 0.42f, cy + r * 0.12f)))
                s
            }
            "crown" -> listOf(
                listOf(
                    p(cx - r * 0.85f, cy + r * 0.5f), p(cx - r * 0.85f, cy - r * 0.25f),
                    p(cx - r * 0.4f, cy + r * 0.12f), p(cx, cy - r * 0.55f),
                    p(cx + r * 0.4f, cy + r * 0.12f), p(cx + r * 0.85f, cy - r * 0.25f),
                    p(cx + r * 0.85f, cy + r * 0.5f), p(cx - r * 0.85f, cy + r * 0.5f)
                ),
                listOf(p(cx - r * 0.85f, cy + r * 0.32f), p(cx + r * 0.85f, cy + r * 0.32f)),
                ellipse(cx, cy - r * 0.62f, r * 0.08f, r * 0.08f, 16),
            )
            "cake" -> listOf(
                rect(cx - r * 0.75f, cy + r * 0.05f, cx + r * 0.75f, cy + r * 0.68f),
                rect(cx - r * 0.52f, cy - r * 0.38f, cx + r * 0.52f, cy + r * 0.05f),
                listOf(p(cx, cy - r * 0.38f), p(cx, cy - r * 0.72f)),
                ellipse(cx, cy - r * 0.82f, r * 0.08f, r * 0.12f, 16),
                smoothStroke(
                    listOf(
                        p(cx - r * 0.75f, cy + r * 0.22f), p(cx - r * 0.45f, cy + r * 0.36f),
                        p(cx - r * 0.15f, cy + r * 0.22f), p(cx + r * 0.15f, cy + r * 0.36f),
                        p(cx + r * 0.45f, cy + r * 0.22f), p(cx + r * 0.75f, cy + r * 0.34f)
                    )
                ),
            )
            "laptop" -> listOf(
                rect(cx - r * 0.68f, cy - r * 0.55f, cx + r * 0.68f, cy + r * 0.25f),
                rect(cx - r * 0.58f, cy - r * 0.45f, cx + r * 0.58f, cy + r * 0.15f),
                listOf(
                    p(cx - r * 0.68f, cy + r * 0.25f), p(cx - r * 0.9f, cy + r * 0.58f),
                    p(cx + r * 0.9f, cy + r * 0.58f), p(cx + r * 0.68f, cy + r * 0.25f)
                ),
            )
            "phone", "mobile" -> listOf(
                rect(cx - r * 0.42f, cy - r * 0.82f, cx + r * 0.42f, cy + r * 0.82f),
                rect(cx - r * 0.34f, cy - r * 0.65f, cx + r * 0.34f, cy + r * 0.55f),
                ellipse(cx, cy + r * 0.68f, r * 0.07f, r * 0.07f, 16),
                listOf(p(cx - r * 0.12f, cy - r * 0.74f), p(cx + r * 0.12f, cy - r * 0.74f)),
            )
            "airplane", "plane" -> listOf(
                listOf(p(cx - r * 0.88f, cy), p(cx + r * 0.88f, cy)),
                listOf(p(cx - r * 0.15f, cy), p(cx - r * 0.52f, cy - r * 0.72f), p(cx + r * 0.18f, cy)),
                listOf(p(cx - r * 0.15f, cy), p(cx - r * 0.52f, cy + r * 0.72f), p(cx + r * 0.18f, cy)),
                listOf(p(cx - r * 0.7f, cy), p(cx - r * 0.9f, cy - r * 0.36f), p(cx - r * 0.52f, cy)),
                listOf(p(cx - r * 0.7f, cy), p(cx - r * 0.9f, cy + r * 0.36f), p(cx - r * 0.52f, cy)),
            )
            "boat", "ship" -> listOf(
                listOf(
                    p(cx - r * 0.85f, cy + r * 0.15f), p(cx + r * 0.85f, cy + r * 0.15f),
                    p(cx + r * 0.55f, cy + r * 0.62f), p(cx - r * 0.55f, cy + r * 0.62f),
                    p(cx - r * 0.85f, cy + r * 0.15f)
                ),
                listOf(p(cx, cy + r * 0.15f), p(cx, cy - r * 0.78f)),
                listOf(p(cx, cy - r * 0.74f), p(cx + r * 0.58f, cy + r * 0.04f), p(cx, cy + r * 0.04f)),
                listOf(
                    p(cx - r * 0.95f, cy + r * 0.72f), p(cx - r * 0.45f, cy + r * 0.66f),
                    p(cx, cy + r * 0.76f), p(cx + r * 0.45f, cy + r * 0.66f), p(cx + r * 0.95f, cy + r * 0.72f)
                ),
            )
            "robot" -> listOf(
                rect(cx - r * 0.48f, cy - r * 0.72f, cx + r * 0.48f, cy - r * 0.15f),
                listOf(p(cx, cy - r * 0.72f), p(cx, cy - r * 0.9f)),
                ellipse(cx, cy - r * 0.95f, r * 0.06f, r * 0.06f, 12),
                ellipse(cx - r * 0.2f, cy - r * 0.48f, r * 0.09f, r * 0.09f, 14),
                ellipse(cx + r * 0.2f, cy - r * 0.48f, r * 0.09f, r * 0.09f, 14),
                listOf(p(cx - r * 0.2f, cy - r * 0.26f), p(cx + r * 0.2f, cy - r * 0.26f)),
                rect(cx - r * 0.55f, cy - r * 0.1f, cx + r * 0.55f, cy + r * 0.58f),
                listOf(p(cx - r * 0.55f, cy + r * 0.05f), p(cx - r * 0.85f, cy + r * 0.35f)),
                listOf(p(cx + r * 0.55f, cy + r * 0.05f), p(cx + r * 0.85f, cy + r * 0.35f)),
                listOf(p(cx - r * 0.26f, cy + r * 0.58f), p(cx - r * 0.26f, cy + r * 0.92f)),
                listOf(p(cx + r * 0.26f, cy + r * 0.58f), p(cx + r * 0.26f, cy + r * 0.92f)),
            )
            "lightning", "bolt" -> listOf(
                listOf(
                    p(cx + r * 0.18f, cy - r * 0.88f), p(cx - r * 0.42f, cy + r * 0.05f),
                    p(cx + r * 0.06f, cy + r * 0.05f), p(cx - r * 0.22f, cy + r * 0.88f),
                    p(cx + r * 0.48f, cy - r * 0.12f), p(cx + r * 0.02f, cy - r * 0.12f),
                    p(cx + r * 0.18f, cy - r * 0.88f)
                )
            )
            "music_note", "music", "note" -> listOf(
                ellipse(cx - r * 0.35f, cy + r * 0.52f, r * 0.22f, r * 0.16f, 24),
                ellipse(cx + r * 0.35f, cy + r * 0.38f, r * 0.22f, r * 0.16f, 24),
                listOf(p(cx - r * 0.13f, cy + r * 0.52f), p(cx - r * 0.13f, cy - r * 0.62f), p(cx + r * 0.57f, cy - r * 0.78f), p(cx + r * 0.57f, cy + r * 0.38f)),
                listOf(p(cx - r * 0.13f, cy - r * 0.4f), p(cx + r * 0.57f, cy - r * 0.56f)),
            )
            "cup", "coffee", "mug" -> listOf(
                listOf(p(cx - r * 0.58f, cy - r * 0.28f), p(cx - r * 0.48f, cy + r * 0.62f), p(cx + r * 0.42f, cy + r * 0.62f), p(cx + r * 0.52f, cy - r * 0.28f), p(cx - r * 0.58f, cy - r * 0.28f)),
                ellipse(cx + r * 0.52f, cy + r * 0.12f, r * 0.28f, r * 0.24f, 22, -85.0, 175.0),
                smoothStroke(listOf(p(cx - r * 0.22f, cy - r * 0.42f), p(cx - r * 0.3f, cy - r * 0.64f), p(cx - r * 0.15f, cy - r * 0.82f))),
                smoothStroke(listOf(p(cx + r * 0.14f, cy - r * 0.42f), p(cx + r * 0.06f, cy - r * 0.64f), p(cx + r * 0.2f, cy - r * 0.82f))),
            )
            "globe", "earth" -> listOf(
                ellipse(cx, cy, r * 0.85f, r * 0.85f, 56),
                ellipse(cx, cy, r * 0.42f, r * 0.85f, 40),
                listOf(p(cx - r * 0.85f, cy), p(cx + r * 0.85f, cy)),
                ellipse(cx, cy - r * 0.35f, r * 0.76f, r * 0.14f, 28, 0.0, 180.0),
                ellipse(cx, cy + r * 0.35f, r * 0.76f, r * 0.14f, 28, 180.0, 180.0),
            )
            "key" -> listOf(
                ellipse(cx - r * 0.45f, cy, r * 0.36f, r * 0.36f, 32),
                ellipse(cx - r * 0.52f, cy, r * 0.12f, r * 0.12f, 16),
                listOf(p(cx - r * 0.09f, cy), p(cx + r * 0.88f, cy)),
                listOf(p(cx + r * 0.55f, cy), p(cx + r * 0.55f, cy + r * 0.3f)),
                listOf(p(cx + r * 0.78f, cy), p(cx + r * 0.78f, cy + r * 0.24f)),
            )
            "gift", "present" -> listOf(
                rect(cx - r * 0.68f, cy - r * 0.3f, cx + r * 0.68f, cy + r * 0.72f),
                rect(cx - r * 0.76f, cy - r * 0.52f, cx + r * 0.76f, cy - r * 0.28f),
                listOf(p(cx, cy - r * 0.52f), p(cx, cy + r * 0.72f)),
                ellipse(cx - r * 0.24f, cy - r * 0.68f, r * 0.24f, r * 0.16f, 20),
                ellipse(cx + r * 0.24f, cy - r * 0.68f, r * 0.24f, r * 0.16f, 20),
            )
            "trophy" -> listOf(
                listOf(p(cx - r * 0.52f, cy - r * 0.72f), p(cx + r * 0.52f, cy - r * 0.72f), p(cx + r * 0.36f, cy + r * 0.08f), p(cx - r * 0.36f, cy + r * 0.08f), p(cx - r * 0.52f, cy - r * 0.72f)),
                ellipse(cx - r * 0.5f, cy - r * 0.4f, r * 0.26f, r * 0.22f, 18, 95.0, 175.0),
                ellipse(cx + r * 0.5f, cy - r * 0.4f, r * 0.26f, r * 0.22f, 18, -85.0, 175.0),
                listOf(p(cx, cy + r * 0.08f), p(cx, cy + r * 0.54f)),
                rect(cx - r * 0.44f, cy + r * 0.54f, cx + r * 0.44f, cy + r * 0.76f),
            )
            "gem", "diamond_gem" -> listOf(
                listOf(p(cx - r * 0.48f, cy - r * 0.58f), p(cx + r * 0.48f, cy - r * 0.58f), p(cx + r * 0.85f, cy - r * 0.12f), p(cx, cy + r * 0.82f), p(cx - r * 0.85f, cy - r * 0.12f), p(cx - r * 0.48f, cy - r * 0.58f)),
                listOf(p(cx - r * 0.85f, cy - r * 0.12f), p(cx + r * 0.85f, cy - r * 0.12f)),
                listOf(p(cx - r * 0.34f, cy - r * 0.12f), p(cx, cy + r * 0.82f), p(cx + r * 0.34f, cy - r * 0.12f)),
                listOf(p(cx - r * 0.48f, cy - r * 0.58f), p(cx - r * 0.34f, cy - r * 0.12f), p(cx, cy - r * 0.58f), p(cx + r * 0.34f, cy - r * 0.12f), p(cx + r * 0.48f, cy - r * 0.58f)),
            )
            "dog", "puppy" -> listOf(
                ellipse(cx, cy, r * 0.58f, r * 0.56f, 40),
                ellipse(cx - r * 0.62f, cy - r * 0.05f, r * 0.22f, r * 0.45f, 20),
                ellipse(cx + r * 0.62f, cy - r * 0.05f, r * 0.22f, r * 0.45f, 20),
                ellipse(cx - r * 0.22f, cy - r * 0.16f, r * 0.08f, r * 0.08f, 12),
                ellipse(cx + r * 0.22f, cy - r * 0.16f, r * 0.08f, r * 0.08f, 12),
                ellipse(cx, cy + r * 0.12f, r * 0.12f, r * 0.09f, 14),
                ellipse(cx - r * 0.14f, cy + r * 0.24f, r * 0.14f, r * 0.14f, 12, 10.0, 160.0),
                ellipse(cx + r * 0.14f, cy + r * 0.24f, r * 0.14f, r * 0.14f, 12, 10.0, 160.0),
            )
            "bird" -> listOf(
                ellipse(cx, cy + r * 0.1f, r * 0.52f, r * 0.36f, 36),
                ellipse(cx + r * 0.48f, cy - r * 0.25f, r * 0.24f, r * 0.24f, 24),
                listOf(p(cx + r * 0.72f, cy - r * 0.28f), p(cx + r * 0.96f, cy - r * 0.2f), p(cx + r * 0.7f, cy - r * 0.14f)),
                ellipse(cx + r * 0.54f, cy - r * 0.3f, r * 0.04f, r * 0.04f, 10),
                listOf(p(cx - r * 0.48f, cy + r * 0.06f), p(cx - r * 0.88f, cy - r * 0.24f), p(cx - r * 0.76f, cy + r * 0.18f), p(cx - r * 0.48f, cy + r * 0.06f)),
                smoothStroke(listOf(p(cx - r * 0.12f, cy + r * 0.08f), p(cx + r * 0.1f, cy - r * 0.14f), p(cx + r * 0.26f, cy + r * 0.12f))),
                listOf(p(cx - r * 0.12f, cy + r * 0.44f), p(cx - r * 0.16f, cy + r * 0.74f)),
                listOf(p(cx + r * 0.14f, cy + r * 0.44f), p(cx + r * 0.12f, cy + r * 0.74f)),
            )
            "leaf" -> listOf(
                smoothStroke(listOf(p(cx - r * 0.65f, cy + r * 0.65f), p(cx - r * 0.55f, cy - r * 0.22f), p(cx + r * 0.65f, cy - r * 0.68f))),
                smoothStroke(listOf(p(cx - r * 0.65f, cy + r * 0.65f), p(cx + r * 0.28f, cy + r * 0.5f), p(cx + r * 0.65f, cy - r * 0.68f))),
                listOf(p(cx - r * 0.65f, cy + r * 0.65f), p(cx + r * 0.55f, cy - r * 0.55f)),
                listOf(p(cx - r * 0.15f, cy + r * 0.15f), p(cx - r * 0.22f, cy - r * 0.2f)),
                listOf(p(cx - r * 0.15f, cy + r * 0.15f), p(cx + r * 0.2f, cy + r * 0.12f)),
            )
            "mandala" -> mandala(cx, cy, r)
            "spirograph" -> spirograph(cx, cy, r)
            "flowchart", "diagram" -> flowchart(cx, cy, r * 1.2f, r * 0.75f)
            else -> listOf(ellipse(cx, cy, r * 0.8f, r * 0.8f, 56))
        }
    }

    fun mandala(cx: Float, cy: Float, r: Float, petals: Int = 8): List<List<PointF>> {
        val strokes = mutableListOf(
            ellipse(cx, cy, r * 0.2f, r * 0.2f, 24),
            ellipse(cx, cy, r * 0.56f, r * 0.56f, 44),
            ellipse(cx, cy, r * 0.92f, r * 0.92f, 56),
        )
        for (i in 0 until petals) {
            val a = 2.0 * PI * i / petals
            strokes.add(
                ellipse(
                    (cx + r * 0.56f * cos(a)).toFloat(),
                    (cy + r * 0.56f * sin(a)).toFloat(),
                    r * 0.24f,
                    r * 0.24f,
                    22
                )
            )
        }
        return strokes
    }

    fun spirograph(cx: Float, cy: Float, r: Float): List<List<PointF>> {
        val pts = ArrayList<PointF>(200)
        val bigR = r * 0.62
        val sr = r * 0.22
        val d = r * 0.36
        for (i in 0 until 200) {
            val t = i * 0.14
            val x = cx + ((bigR - sr) * cos(t) + d * cos(((bigR - sr) / sr) * t)).toFloat()
            val y = cy + ((bigR - sr) * sin(t) - d * sin(((bigR - sr) / sr) * t)).toFloat()
            pts.add(p(x, y))
        }
        return listOf(pts)
    }

    fun flowchart(cx: Float, cy: Float, halfW: Float, halfH: Float): List<List<PointF>> {
        val bw = halfW * 0.44f
        val bh = halfH * 0.34f
        val lx = cx - halfW * 0.55f
        val rx = cx + halfW * 0.55f
        val out = mutableListOf(
            rect(lx - bw, cy - bh, lx + bw, cy + bh),
            rect(cx - bw * 0.8f, cy - bh, cx + bw * 0.8f, cy + bh),
            rect(rx - bw, cy - bh, rx + bw, cy + bh),
        )
        out.addAll(arrow(lx + bw, cy, cx - bw * 0.8f, cy, bh * 0.35f))
        out.addAll(arrow(cx + bw * 0.8f, cy, rx - bw, cy, bh * 0.35f))
        return out
    }

    private fun g(vararg strokes: List<Pair<Float, Float>>): List<List<Pair<Float, Float>>> = strokes.toList()

    private val GLYPHS: Map<Char, List<List<Pair<Float, Float>>>> = mapOf(
        'A' to g(listOf(0f to 1f, 0.5f to 0f, 1f to 1f), listOf(0.2f to 0.65f, 0.8f to 0.65f)),
        'B' to g(listOf(0f to 1f, 0f to 0f, 0.75f to 0f, 0.95f to 0.22f, 0.75f to 0.48f, 0f to 0.48f), listOf(0.75f to 0.48f, 1f to 0.74f, 0.75f to 1f, 0f to 1f)),
        'C' to g(listOf(0.95f to 0.2f, 0.65f to 0f, 0.25f to 0f, 0f to 0.25f, 0f to 0.75f, 0.25f to 1f, 0.65f to 1f, 0.95f to 0.8f)),
        'D' to g(listOf(0f to 0f, 0f to 1f, 0.58f to 1f, 0.95f to 0.72f, 0.95f to 0.28f, 0.58f to 0f, 0f to 0f)),
        'E' to g(listOf(0.9f to 0f, 0f to 0f, 0f to 1f, 0.9f to 1f), listOf(0f to 0.5f, 0.72f to 0.5f)),
        'F' to g(listOf(0.9f to 0f, 0f to 0f, 0f to 1f), listOf(0f to 0.5f, 0.72f to 0.5f)),
        'G' to g(listOf(0.95f to 0.2f, 0.65f to 0f, 0.25f to 0f, 0f to 0.25f, 0f to 0.75f, 0.25f to 1f, 0.75f to 1f, 0.95f to 0.78f, 0.95f to 0.52f, 0.5f to 0.52f)),
        'H' to g(listOf(0f to 0f, 0f to 1f), listOf(0.95f to 0f, 0.95f to 1f), listOf(0f to 0.5f, 0.95f to 0.5f)),
        'I' to g(listOf(0.2f to 0f, 0.8f to 0f), listOf(0.5f to 0f, 0.5f to 1f), listOf(0.2f to 1f, 0.8f to 1f)),
        'J' to g(listOf(0.85f to 0f, 0.85f to 0.78f, 0.6f to 1f, 0.25f to 1f, 0.05f to 0.78f)),
        'K' to g(listOf(0f to 0f, 0f to 1f), listOf(0.95f to 0f, 0f to 0.54f, 0.95f to 1f)),
        'L' to g(listOf(0f to 0f, 0f to 1f, 0.9f to 1f)),
        'M' to g(listOf(0f to 1f, 0f to 0f, 0.5f to 0.58f, 1f to 0f, 1f to 1f)),
        'N' to g(listOf(0f to 1f, 0f to 0f, 0.95f to 1f, 0.95f to 0f)),
        'O' to g(listOf(0.25f to 0f, 0.75f to 0f, 1f to 0.28f, 1f to 0.72f, 0.75f to 1f, 0.25f to 1f, 0f to 0.72f, 0f to 0.28f, 0.25f to 0f)),
        'P' to g(listOf(0f to 1f, 0f to 0f, 0.75f to 0f, 0.95f to 0.24f, 0.75f to 0.5f, 0f to 0.5f)),
        'Q' to g(listOf(0.25f to 0f, 0.75f to 0f, 1f to 0.28f, 1f to 0.72f, 0.75f to 1f, 0.25f to 1f, 0f to 0.72f, 0f to 0.28f, 0.25f to 0f), listOf(0.58f to 0.68f, 1f to 1.05f)),
        'R' to g(listOf(0f to 1f, 0f to 0f, 0.75f to 0f, 0.95f to 0.24f, 0.75f to 0.5f, 0f to 0.5f), listOf(0.5f to 0.5f, 0.95f to 1f)),
        'S' to g(listOf(0.95f to 0.16f, 0.7f to 0f, 0.25f to 0f, 0f to 0.2f, 0.22f to 0.48f, 0.75f to 0.54f, 1f to 0.78f, 0.75f to 1f, 0.25f to 1f, 0f to 0.84f)),
        'T' to g(listOf(0f to 0f, 1f to 0f), listOf(0.5f to 0f, 0.5f to 1f)),
        'U' to g(listOf(0f to 0f, 0f to 0.75f, 0.25f to 1f, 0.75f to 1f, 1f to 0.75f, 1f to 0f)),
        'V' to g(listOf(0f to 0f, 0.5f to 1f, 1f to 0f)),
        'W' to g(listOf(0f to 0f, 0.22f to 1f, 0.5f to 0.52f, 0.78f to 1f, 1f to 0f)),
        'X' to g(listOf(0f to 0f, 1f to 1f), listOf(1f to 0f, 0f to 1f)),
        'Y' to g(listOf(0f to 0f, 0.5f to 0.52f, 1f to 0f), listOf(0.5f to 0.52f, 0.5f to 1f)),
        'Z' to g(listOf(0f to 0f, 1f to 0f, 0f to 1f, 1f to 1f)),
        '0' to g(listOf(0.25f to 0f, 0.75f to 0f, 1f to 0.28f, 1f to 0.72f, 0.75f to 1f, 0.25f to 1f, 0f to 0.72f, 0f to 0.28f, 0.25f to 0f), listOf(0.15f to 0.85f, 0.85f to 0.15f)),
        '1' to g(listOf(0.25f to 0.22f, 0.55f to 0f, 0.55f to 1f), listOf(0.2f to 1f, 0.85f to 1f)),
        '2' to g(listOf(0f to 0.22f, 0.28f to 0f, 0.75f to 0f, 0.95f to 0.24f, 0f to 1f, 1f to 1f)),
        '3' to g(listOf(0f to 0.15f, 0.25f to 0f, 0.75f to 0f, 0.95f to 0.25f, 0.65f to 0.48f, 0.35f to 0.48f), listOf(0.65f to 0.48f, 1f to 0.74f, 0.75f to 1f, 0.25f to 1f, 0f to 0.85f)),
        '4' to g(listOf(0.75f to 1f, 0.75f to 0f, 0f to 0.68f, 1f to 0.68f)),
        '5' to g(listOf(0.95f to 0f, 0.05f to 0f, 0.05f to 0.46f, 0.72f to 0.46f, 0.95f to 0.72f, 0.72f to 1f, 0.2f to 1f, 0f to 0.84f)),
        '6' to g(listOf(0.9f to 0.15f, 0.65f to 0f, 0.25f to 0f, 0f to 0.3f, 0f to 0.78f, 0.25f to 1f, 0.75f to 1f, 0.95f to 0.76f, 0.75f to 0.5f, 0f to 0.5f)),
        '7' to g(listOf(0f to 0f, 1f to 0f, 0.32f to 1f)),
        '8' to g(listOf(0.25f to 0f, 0.75f to 0f, 0.95f to 0.22f, 0.75f to 0.48f, 0.25f to 0.48f, 0.05f to 0.22f, 0.25f to 0f), listOf(0.25f to 0.48f, 0f to 0.75f, 0.25f to 1f, 0.75f to 1f, 1f to 0.75f, 0.75f to 0.48f)),
        '9' to g(listOf(0.95f to 0.5f, 0.25f to 0.5f, 0f to 0.24f, 0.25f to 0f, 0.75f to 0f, 0.95f to 0.24f, 0.95f to 0.76f, 0.68f to 1f, 0.2f to 1f)),
        '!' to g(listOf(0.5f to 0f, 0.5f to 0.72f), listOf(0.5f to 0.9f, 0.5f to 1f)),
        '?' to g(listOf(0.1f to 0.2f, 0.35f to 0f, 0.72f to 0f, 0.95f to 0.24f, 0.5f to 0.55f, 0.5f to 0.72f), listOf(0.5f to 0.9f, 0.5f to 1f)),
        '-' to g(listOf(0.15f to 0.5f, 0.85f to 0.5f)),
        '+' to g(listOf(0.15f to 0.5f, 0.85f to 0.5f), listOf(0.5f to 0.2f, 0.5f to 0.8f)),
        '.' to g(listOf(0.45f to 0.92f, 0.55f to 1f)),
    )

    /** Converts text into clean multi-stroke pixel coordinates centered at (cx, cy). */
    fun textToStrokes(text: String, cx: Float, cy: Float, height: Float = 84f): List<List<PointF>> {
        val clean = text.uppercase().trim()
        if (clean.isEmpty()) return emptyList()
        val lines = clean.lines().take(4)
        val charH = height.coerceIn(28f, 180f)
        val charW = charH * 0.58f
        val gapX = charH * 0.24f
        val lineH = charH * 1.45f
        val out = mutableListOf<List<PointF>>()
        val startY = cy - ((lines.size - 1) * lineH + charH) * 0.5f

        for ((li, line) in lines.withIndex()) {
            val totalW = line.length * charW + maxOf(0, line.length - 1) * gapX
            var x = cx - totalW * 0.5f
            val y = startY + li * lineH
            for (ch in line) {
                val glyph = GLYPHS[ch]
                if (glyph != null) {
                    for (stroke in glyph) {
                        out.add(stroke.map { (gx, gy) -> p(x + gx * charW, y + gy * charH) })
                    }
                }
                x += charW + gapX
            }
        }
        return out
    }
}
