package com.glider.agent

import android.graphics.PointF
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Pure-Kotlin SVG sanitizer, SVG-to-stroke converter & deterministic cubic-Bezier
 * helper for Glider Android (`VBMartino/svgloop` + `image-to-svg` safety rules).
 */
object SvgDrawingHelper {

    private const val MAX_SVG_BYTES = 1_048_576 // 1 MiB
    private val FORBIDDEN_TAGS = setOf(
        "script", "style", "foreignobject", "iframe", "object", "embed",
        "image", "feimage", "animate", "animatetransform", "animatemotion",
        "set", "audio", "video",
    )
    private val DTD_RE = Regex("<!\\s*(DOCTYPE|ENTITY)", RegexOption.IGNORE_CASE)
    private val EXT_REF_RE = Regex("(https?:|ftp:|javascript:|vbscript:|data:)", RegexOption.IGNORE_CASE)
    private val TOKEN_RE = Regex("[MmLlHhVvCcQqZz]|[-+]?(?:\\d+\\.?\\d*|\\.\\d+)(?:[eE][-+]?\\d+)?")
    private val NUM_RE = Regex("[-+]?(?:\\d+\\.?\\d*|\\.\\d+)")

    data class ParseResult(val strokes: List<List<PointF>>, val removedItems: List<String>, val error: String? = null)

    fun cubicBezierPath(p0: PointF, p1: PointF, p2: PointF, p3: PointF, steps: Int = 10): List<PointF> {
        val n = steps.coerceAtLeast(2)
        val out = ArrayList<PointF>(n + 1)
        for (i in 0..n) {
            val t = i.toFloat() / n.toFloat()
            val mt = 1f - t
            val x = mt * mt * mt * p0.x + 3f * mt * mt * t * p1.x + 3f * mt * t * t * p2.x + t * t * t * p3.x
            val y = mt * mt * mt * p0.y + 3f * mt * mt * t * p1.y + 3f * mt * t * t * p2.y + t * t * t * p3.y
            out.add(PointF(x, y))
        }
        return out
    }

    private fun quadBezierPath(p0: PointF, p1: PointF, p2: PointF, steps: Int = 8): List<PointF> {
        val n = steps.coerceAtLeast(2)
        val out = ArrayList<PointF>(n + 1)
        for (i in 0..n) {
            val t = i.toFloat() / n.toFloat()
            val mt = 1f - t
            val x = mt * mt * p0.x + 2f * mt * t * p1.x + t * t * p2.x
            val y = mt * mt * p0.y + 2f * mt * t * p1.y + t * t * p2.y
            out.add(PointF(x, y))
        }
        return out
    }

    fun svgToStrokes(
        rawSvg: String,
        cx: Float = 500f,
        cy: Float = 500f,
        rx: Float = 260f,
        ry: Float = 260f,
    ): ParseResult {
        val raw = rawSvg.trim()
        if (raw.isEmpty()) return ParseResult(emptyList(), emptyList(), "empty_svg")
        if (raw.toByteArray(Charsets.UTF_8).size > MAX_SVG_BYTES) {
            return ParseResult(emptyList(), emptyList(), "svg_too_large")
        }
        if (DTD_RE.containsMatchIn(raw)) {
            return ParseResult(emptyList(), emptyList(), "svg_forbidden_dtd")
        }

        val doc = try {
            val dbf = DocumentBuilderFactory.newInstance()
            dbf.isNamespaceAware = false
            dbf.setExpandEntityReferences(false)
            try { dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) } catch (_: Throwable) {}
            try { dbf.setFeature("http://xml.org/sax/features/external-general-entities", false) } catch (_: Throwable) {}
            try { dbf.setFeature("http://xml.org/sax/features/external-parameter-entities", false) } catch (_: Throwable) {}
            dbf.newDocumentBuilder().parse(InputSource(StringReader(raw)))
        } catch (e: Exception) {
            return ParseResult(emptyList(), emptyList(), "invalid_svg_xml")
        }

        val root = doc.documentElement ?: return ParseResult(emptyList(), emptyList(), "empty_svg")
        if (localName(root.tagName) != "svg") {
            return ParseResult(emptyList(), emptyList(), "root_not_svg")
        }

        val removed = mutableListOf<String>()
        val rawStrokes = mutableListOf<List<PointF>>()

        fun walk(el: Element) {
            val attrs = el.attributes
            val toDrop = mutableListOf<String>()
            for (i in 0 until attrs.length) {
                val a = attrs.item(i)
                val al = localName(a.nodeName)
                val av = a.nodeValue.orEmpty()
                if (al.startsWith("on") || ((al == "href" || al == "src" || al == "xlink:href") && EXT_REF_RE.containsMatchIn(av))) {
                    toDrop.add(a.nodeName)
                    removed.add("attr:$al")
                } else if (av.contains("url(", ignoreCase = true)) {
                    toDrop.add(a.nodeName)
                    removed.add("url:$al")
                }
            }
            toDrop.forEach { el.removeAttribute(it) }

            when (localName(el.tagName)) {
                "path" -> rawStrokes.addAll(parsePathD(el.getAttribute("d")))
                "line" -> rawStrokes.add(
                    listOf(
                        PointF(flt(el, "x1"), flt(el, "y1")),
                        PointF(flt(el, "x2"), flt(el, "y2")),
                    )
                )
                "rect" -> {
                    val x = flt(el, "x"); val y = flt(el, "y")
                    val w = flt(el, "width"); val h = flt(el, "height")
                    if (w > 0f && h > 0f) {
                        rawStrokes.add(listOf(PointF(x, y), PointF(x + w, y), PointF(x + w, y + h), PointF(x, y + h), PointF(x, y)))
                    }
                }
                "circle" -> {
                    val ox = flt(el, "cx"); val oy = flt(el, "cy"); val r = flt(el, "r")
                    if (r > 0f) {
                        val segs = 28
                        rawStrokes.add((0..segs).map { k ->
                            val ang = (2.0 * Math.PI * k / segs).toFloat()
                            PointF(ox + r * cos(ang), oy + r * sin(ang))
                        })
                    }
                }
                "ellipse" -> {
                    val ox = flt(el, "cx"); val oy = flt(el, "cy")
                    val erx = flt(el, "rx"); val ery = flt(el, "ry")
                    if (erx > 0f && ery > 0f) {
                        val segs = 28
                        rawStrokes.add((0..segs).map { k ->
                            val ang = (2.0 * Math.PI * k / segs).toFloat()
                            PointF(ox + erx * cos(ang), oy + ery * sin(ang))
                        })
                    }
                }
                "polyline" -> parsePoints(el.getAttribute("points")).takeIf { it.size >= 2 }?.let { rawStrokes.add(it) }
                "polygon" -> parsePoints(el.getAttribute("points")).takeIf { it.size >= 2 }?.let { pts ->
                    val closed = pts.toMutableList()
                    closed.add(pts[0])
                    rawStrokes.add(closed)
                }
            }

            val children = el.childNodes
            for (i in 0 until children.length) {
                val n = children.item(i)
                if (n.nodeType == Node.ELEMENT_NODE) {
                    val childEl = n as Element
                    val lt = localName(childEl.tagName)
                    if (lt in FORBIDDEN_TAGS) {
                        removed.add("tag:$lt")
                    } else {
                        walk(childEl)
                    }
                }
            }
        }

        walk(root)
        if (rawStrokes.isEmpty()) return ParseResult(emptyList(), removed, "empty_svg_strokes")

        val vb = NUM_RE.findAll(root.getAttribute("viewBox")).mapNotNull { it.value.toFloatOrNull() }.toList()
        val minX: Float
        val minY: Float
        val bw: Float
        val bh: Float
        if (vb.size == 4 && vb[2] > 0f && vb[3] > 0f) {
            minX = vb[0]; minY = vb[1]; bw = vb[2]; bh = vb[3]
        } else {
            val allPts = rawStrokes.flatten()
            minX = allPts.minOf { it.x }
            minY = allPts.minOf { it.y }
            bw = (allPts.maxOf { it.x } - minX).coerceAtLeast(1e-3f)
            bh = (allPts.maxOf { it.y } - minY).coerceAtLeast(1e-3f)
        }

        val scale = min((rx * 2f) / bw, (ry * 2f) / bh)
        val midX = minX + bw * 0.5f
        val midY = minY + bh * 0.5f
        val mapped = rawStrokes.take(56).mapNotNull { st ->
            val pts = st.map { pt ->
                PointF(
                    (cx + (pt.x - midX) * scale).coerceIn(5f, 995f),
                    (cy + (pt.y - midY) * scale).coerceIn(5f, 995f),
                )
            }
            if (pts.size >= 2) pts else null
        }
        return ParseResult(mapped, removed, null)
    }

    private fun localName(tag: String): String =
        tag.substringAfter(':', tag).lowercase()

    private fun flt(el: Element, attr: String): Float =
        el.getAttribute(attr).trim().removeSuffix("px").toFloatOrNull() ?: 0f

    private fun parsePoints(raw: String): List<PointF> {
        val nums = NUM_RE.findAll(raw).mapNotNull { it.value.toFloatOrNull() }.toList()
        val out = mutableListOf<PointF>()
        var i = 0
        while (i + 1 < nums.size) {
            out.add(PointF(nums[i], nums[i + 1]))
            i += 2
        }
        return out
    }

    private fun parsePathD(d: String): List<List<PointF>> {
        val tokens = TOKEN_RE.findAll(d).map { it.value }.toList()
        val strokes = mutableListOf<List<PointF>>()
        var cur = mutableListOf<PointF>()
        var cx = 0f; var cy = 0f; var sx = 0f; var sy = 0f
        var cmd = ""
        var i = 0

        fun isNum(): Boolean = i < tokens.size && tokens[i].firstOrNull()?.isLetter() != true
        fun num(): Float = tokens[i++].toFloatOrNull() ?: 0f

        while (i < tokens.size) {
            if (tokens[i].length == 1 && tokens[i][0].isLetter()) {
                cmd = tokens[i++]
            }
            if (cmd.isEmpty()) break
            val rel = cmd[0].isLowerCase()
            when (cmd[0].uppercaseChar()) {
                'M' -> {
                    if (cur.size >= 2) strokes.add(cur)
                    cur = mutableListOf()
                    var first = true
                    while (isNum()) {
                        var nx = num(); var ny = num()
                        if (rel) { nx += cx; ny += cy }
                        cx = nx; cy = ny
                        if (first) { sx = cx; sy = cy; first = false }
                        cur.add(PointF(cx, cy))
                    }
                    cmd = if (rel) "l" else "L"
                }
                'L' -> while (isNum()) {
                    var nx = num(); var ny = num()
                    if (rel) { nx += cx; ny += cy }
                    cx = nx; cy = ny
                    cur.add(PointF(cx, cy))
                }
                'H' -> while (isNum()) {
                    cx = num() + if (rel) cx else 0f
                    cur.add(PointF(cx, cy))
                }
                'V' -> while (isNum()) {
                    cy = num() + if (rel) cy else 0f
                    cur.add(PointF(cx, cy))
                }
                'C' -> while (isNum()) {
                    var x1 = num(); var y1 = num(); var x2 = num(); var y2 = num(); var x = num(); var y = num()
                    if (rel) { x1 += cx; y1 += cy; x2 += cx; y2 += cy; x += cx; y += cy }
                    val seg = cubicBezierPath(PointF(cx, cy), PointF(x1, y1), PointF(x2, y2), PointF(x, y))
                    if (cur.isNotEmpty()) cur.addAll(seg.drop(1)) else cur.addAll(seg)
                    cx = x; cy = y
                }
                'Q' -> while (isNum()) {
                    var x1 = num(); var y1 = num(); var x = num(); var y = num()
                    if (rel) { x1 += cx; y1 += cy; x += cx; y += cy }
                    val seg = quadBezierPath(PointF(cx, cy), PointF(x1, y1), PointF(x, y))
                    if (cur.isNotEmpty()) cur.addAll(seg.drop(1)) else cur.addAll(seg)
                    cx = x; cy = y
                }
                'Z' -> {
                    if (cur.isNotEmpty()) {
                        cur.add(PointF(sx, sy))
                        if (cur.size >= 2) strokes.add(cur)
                        cur = mutableListOf()
                    }
                    cx = sx; cy = sy
                    cmd = ""
                }
                else -> {
                    if (isNum()) i++
                    cmd = ""
                }
            }
        }
        if (cur.size >= 2) strokes.add(cur)
        return strokes
    }
}
