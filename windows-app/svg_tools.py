"""
Vector SVG sanitizer, SVG-to-stroke converter, deterministic Bezier path
interpolation, and lightweight screenshot diff helper for Glider Desktop.

Implements the PDF architecture recommendations without extra dependencies:
- `clean_svg`: modeled on VBMartino/svgloop + image-to-svg limits (<= 1 MiB,
  UTF-8 static SVG, strips <script>, <style>, <foreignObject>, on* handlers,
  external url()/href, embedded images, and animation tags).
- `svg_to_strokes`: converts clean SVG primitives and path commands into
  normalized polylines suitable for accurate Win32/canvas drawing.
- `cubic_bezier_path`: deterministic zero-jitter cubic-Bezier interpolation.
- `compare_images_diff`: fast luminance/RGB diff % (`capture_diff` pattern).
"""

from __future__ import annotations

import math
import re
import xml.etree.ElementTree as ET
from typing import List, Optional, Tuple

from PIL import Image, ImageChops, ImageStat

Point = Tuple[float, float]
Stroke = List[Point]

MAX_SVG_BYTES = 1_048_576  # 1 MiB (per truongminhkhanng/image-to-svg limits)

_FORBIDDEN_TAGS = {
    "script",
    "style",
    "foreignobject",
    "iframe",
    "object",
    "embed",
    "image",
    "feimage",
    "animate",
    "animatetransform",
    "animatemotion",
    "set",
    "audio",
    "video",
}

_EXT_REF_RE = re.compile(r"(https?:|ftp:|javascript:|vbscript:|data:)", re.IGNORECASE)
_URL_FUNC_RE = re.compile(r"url\s*\([^)]*\)", re.IGNORECASE)
_TOKEN_RE = re.compile(
    r"[MmLlHhVvCcSsQqTtZz]|[-+]?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?"
)


def _local_tag(tag: str) -> str:
    if "}" in tag:
        return tag.split("}", 1)[1].lower()
    return tag.lower()


def clean_svg(svg_text: str) -> Tuple[str, List[str]]:
    """
    Sanitizes raw SVG XML strictly. Returns (cleaned_svg_xml, removed_items).
    Raises ValueError if input exceeds 1 MiB or is invalid XML.
    """
    raw = (svg_text or "").strip()
    if not raw:
        raise ValueError("empty_svg")
    raw_bytes = raw.encode("utf-8")
    if len(raw_bytes) > MAX_SVG_BYTES:
        raise ValueError(f"svg_too_large:{len(raw_bytes)}>{MAX_SVG_BYTES}")
    # Strip DOCTYPE / ENTITY declarations to prevent XML entity expansion attacks
    if re.search(r"<!\s*(DOCTYPE|ENTITY)", raw, re.IGNORECASE):
        raise ValueError("svg_forbidden_dtd")

    try:
        root = ET.fromstring(raw)
    except ET.ParseError as exc:
        raise ValueError(f"invalid_svg_xml:{exc}") from exc

    if _local_tag(root.tag) != "svg":
        raise ValueError("root_not_svg")

    removed: List[str] = []

    def _scrub(elem: ET.Element) -> None:
        # Remove forbidden child elements
        for child in list(elem):
            lt = _local_tag(child.tag)
            if lt in _FORBIDDEN_TAGS:
                removed.append(f"tag:{lt}")
                elem.remove(child)
            else:
                _scrub(child)
        # Remove dangerous attributes
        for attr in list(elem.attrib.keys()):
            al = _local_tag(attr)
            val = elem.attrib[attr]
            if al.startswith("on"):
                removed.append(f"attr:{al}")
                del elem.attrib[attr]
            elif al in ("href", "xlink:href", "src") and _EXT_REF_RE.search(val):
                removed.append(f"ext:{al}")
                del elem.attrib[attr]
            elif _URL_FUNC_RE.search(val):
                # Strip external url(...) references while preserving plain style values
                cleaned_val = _URL_FUNC_RE.sub("", val).strip()
                if cleaned_val != val:
                    removed.append(f"url:{al}")
                if cleaned_val:
                    elem.attrib[attr] = cleaned_val
                else:
                    del elem.attrib[attr]

    _scrub(root)
    return ET.tostring(root, encoding="unicode"), removed


def cubic_bezier_path(
    p0: Point,
    p1: Point,
    p2: Point,
    p3: Point,
    steps: int = 12,
) -> Stroke:
    """Deterministic zero-jitter cubic-Bezier curve interpolation."""
    n = max(2, int(steps))
    pts: Stroke = []
    for i in range(n + 1):
        t = i / n
        mt = 1.0 - t
        x = (
            mt * mt * mt * p0[0]
            + 3.0 * mt * mt * t * p1[0]
            + 3.0 * mt * t * t * p2[0]
            + t * t * t * p3[0]
        )
        y = (
            mt * mt * mt * p0[1]
            + 3.0 * mt * mt * t * p1[1]
            + 3.0 * mt * t * t * p2[1]
            + t * t * t * p3[1]
        )
        pts.append((x, y))
    return pts


def _quad_bezier_path(p0: Point, p1: Point, p2: Point, steps: int = 10) -> Stroke:
    n = max(2, int(steps))
    pts: Stroke = []
    for i in range(n + 1):
        t = i / n
        mt = 1.0 - t
        x = mt * mt * p0[0] + 2.0 * mt * t * p1[0] + t * t * p2[0]
        y = mt * mt * p0[1] + 2.0 * mt * t * p1[1] + t * t * p2[1]
        pts.append((x, y))
    return pts


def _parse_path_d(d: str, samples: int = 10) -> List[Stroke]:
    tokens = _TOKEN_RE.findall(d or "")
    strokes: List[Stroke] = []
    cur: Stroke = []
    cx = cy = sx = sy = 0.0
    last_c: Optional[Point] = None
    last_q: Optional[Point] = None
    cmd = ""
    i = 0

    def _num() -> float:
        nonlocal i
        v = float(tokens[i])
        i += 1
        return v

    def _is_num() -> bool:
        return i < len(tokens) and not tokens[i].isalpha()

    while i < len(tokens):
        if tokens[i].isalpha():
            cmd = tokens[i]
            i += 1
        if not cmd:
            break
        rel = cmd.islower()
        uc = cmd.upper()

        if uc == "M":
            if cur:
                strokes.append(cur)
                cur = []
            first = True
            while _is_num():
                nx, ny = _num(), _num()
                if rel:
                    nx += cx
                    ny += cy
                cx, cy = nx, ny
                if first:
                    sx, sy = cx, cy
                    cur = [(cx, cy)]
                    first = False
                else:
                    cur.append((cx, cy))
            last_c = last_q = None
            cmd = "l" if rel else "L"
        elif uc == "L":
            while _is_num():
                nx, ny = _num(), _num()
                if rel:
                    nx += cx
                    ny += cy
                cx, cy = nx, ny
                if not cur:
                    cur = [(cx, cy)]
                else:
                    cur.append((cx, cy))
            last_c = last_q = None
        elif uc == "H":
            while _is_num():
                nx = _num() + (cx if rel else 0.0)
                cx = nx
                cur.append((cx, cy))
            last_c = last_q = None
        elif uc == "V":
            while _is_num():
                ny = _num() + (cy if rel else 0.0)
                cy = ny
                cur.append((cx, cy))
            last_c = last_q = None
        elif uc == "C":
            while _is_num():
                x1, y1, x2, y2, x, y = (_num() for _ in range(6))
                if rel:
                    x1 += cx; y1 += cy; x2 += cx; y2 += cy; x += cx; y += cy
                seg = cubic_bezier_path((cx, cy), (x1, y1), (x2, y2), (x, y), samples)
                cur.extend(seg[1:] if cur else seg)
                cx, cy = x, y
                last_c = (x2, y2)
                last_q = None
        elif uc == "S":
            while _is_num():
                x2, y2, x, y = (_num() for _ in range(4))
                if rel:
                    x2 += cx; y2 += cy; x += cx; y += cy
                if last_c is not None:
                    x1, y1 = 2 * cx - last_c[0], 2 * cy - last_c[1]
                else:
                    x1, y1 = cx, cy
                seg = cubic_bezier_path((cx, cy), (x1, y1), (x2, y2), (x, y), samples)
                cur.extend(seg[1:] if cur else seg)
                cx, cy = x, y
                last_c = (x2, y2)
                last_q = None
        elif uc == "Q":
            while _is_num():
                x1, y1, x, y = (_num() for _ in range(4))
                if rel:
                    x1 += cx; y1 += cy; x += cx; y += cy
                seg = _quad_bezier_path((cx, cy), (x1, y1), (x, y), samples)
                cur.extend(seg[1:] if cur else seg)
                cx, cy = x, y
                last_q = (x1, y1)
                last_c = None
        elif uc == "T":
            while _is_num():
                x, y = _num(), _num()
                if rel:
                    x += cx; y += cy
                if last_q is not None:
                    x1, y1 = 2 * cx - last_q[0], 2 * cy - last_q[1]
                else:
                    x1, y1 = cx, cy
                seg = _quad_bezier_path((cx, cy), (x1, y1), (x, y), samples)
                cur.extend(seg[1:] if cur else seg)
                cx, cy = x, y
                last_q = (x1, y1)
                last_c = None
        elif uc == "Z":
            if cur:
                cur.append((sx, sy))
                strokes.append(cur)
                cur = []
            cx, cy = sx, sy
            last_c = last_q = None
            cmd = ""
        else:
            # Skip unknown parameter gracefully
            if _is_num():
                i += 1
            cmd = ""

    if len(cur) >= 2:
        strokes.append(cur)
    return [s for s in strokes if len(s) >= 2]


def _flt(elem: ET.Element, key: str, default: float = 0.0) -> float:
    raw = str(elem.attrib.get(key, default)).strip().rstrip("px")
    try:
        return float(raw)
    except ValueError:
        return default


def _parse_points_attr(raw: str) -> Stroke:
    nums = [float(x) for x in re.findall(r"[-+]?(?:\d+\.?\d*|\.\d+)", raw or "")]
    return [(nums[k], nums[k + 1]) for k in range(0, len(nums) - 1, 2)]


def svg_to_strokes(
    svg_text: str,
    cx: float = 500.0,
    cy: float = 500.0,
    rx: float = 220.0,
    ry: float = 220.0,
    samples_per_curve: int = 10,
) -> Tuple[List[Stroke], List[str]]:
    """
    Sanitizes SVG via `clean_svg` and converts primitives/paths into aspect-preserved
    strokes mapped into the box centered at (cx, cy) with half-extents (rx, ry).
    Returns (strokes, sanitizer_removed_items).
    """
    cleaned, removed = clean_svg(svg_text)
    root = ET.fromstring(cleaned)
    raw_strokes: List[Stroke] = []

    for elem in root.iter():
        lt = _local_tag(elem.tag)
        if lt == "path":
            raw_strokes.extend(_parse_path_d(elem.attrib.get("d", ""), samples_per_curve))
        elif lt == "line":
            raw_strokes.append([
                (_flt(elem, "x1"), _flt(elem, "y1")),
                (_flt(elem, "x2"), _flt(elem, "y2")),
            ])
        elif lt == "rect":
            x, y = _flt(elem, "x"), _flt(elem, "y")
            w, h = _flt(elem, "width"), _flt(elem, "height")
            if w > 0 and h > 0:
                raw_strokes.append([(x, y), (x + w, y), (x + w, y + h), (x, y + h), (x, y)])
        elif lt == "circle":
            ox, oy, r = _flt(elem, "cx"), _flt(elem, "cy"), _flt(elem, "r")
            if r > 0:
                segs = 28
                raw_strokes.append([
                    (ox + r * math.cos(2 * math.pi * k / segs), oy + r * math.sin(2 * math.pi * k / segs))
                    for k in range(segs + 1)
                ])
        elif lt == "ellipse":
            ox, oy = _flt(elem, "cx"), _flt(elem, "cy")
            erx, ery = _flt(elem, "rx"), _flt(elem, "ry")
            if erx > 0 and ery > 0:
                segs = 28
                raw_strokes.append([
                    (ox + erx * math.cos(2 * math.pi * k / segs), oy + ery * math.sin(2 * math.pi * k / segs))
                    for k in range(segs + 1)
                ])
        elif lt == "polyline":
            pts = _parse_points_attr(elem.attrib.get("points", ""))
            if len(pts) >= 2:
                raw_strokes.append(pts)
        elif lt == "polygon":
            pts = _parse_points_attr(elem.attrib.get("points", ""))
            if len(pts) >= 2:
                pts.append(pts[0])
                raw_strokes.append(pts)

    if not raw_strokes:
        return [], removed

    # Fit uniformly preserving aspect ratio using viewBox or tight point bounds
    vb = root.attrib.get("viewBox", "")
    vb_nums = [float(x) for x in re.findall(r"[-+]?(?:\d+\.?\d*|\.\d+)", vb)]
    if len(vb_nums) == 4 and vb_nums[2] > 0 and vb_nums[3] > 0:
        min_x, min_y = vb_nums[0], vb_nums[1]
        bw, bh = vb_nums[2], vb_nums[3]
    else:
        xs = [pt[0] for st in raw_strokes for pt in st]
        ys = [pt[1] for st in raw_strokes for pt in st]
        min_x, max_x = min(xs), max(xs)
        min_y, max_y = min(ys), max(ys)
        bw = max(1e-3, max_x - min_x)
        bh = max(1e-3, max_y - min_y)

    scale = min((rx * 2.0) / bw, (ry * 2.0) / bh)
    mid_x = min_x + bw * 0.5
    mid_y = min_y + bh * 0.5

    mapped: List[Stroke] = []
    for st in raw_strokes[:64]:  # Cap strokes so canvas drawing stays responsive
        ms = [
            (
                max(5.0, min(995.0, cx + (px - mid_x) * scale)),
                max(5.0, min(995.0, cy + (py - mid_y) * scale)),
            )
            for px, py in st
        ]
        if len(ms) >= 2:
            mapped.append(ms)
    return mapped, removed


def compare_images_diff(img_a: Image.Image, img_b: Image.Image, sample_w: int = 160) -> Tuple[float, float]:
    """
    Fast `capture_diff` percentage between two PIL images.
    Returns (changed_pixel_pct_0_100, mean_abs_delta_0_255).
    """
    try:
        a = img_a.convert("RGB")
        b = img_b.convert("RGB")
        ratio = float(sample_w) / max(1.0, float(a.width))
        sh = max(24, int(a.height * ratio))
        sa = a.resize((sample_w, sh), Image.Resampling.BILINEAR)
        sb = b.resize((sample_w, sh), Image.Resampling.BILINEAR)
        diff = ImageChops.difference(sa, sb).convert("L")
        mean_delta = float(ImageStat.Stat(diff).mean[0])
        hist = diff.histogram()
        total = max(1, sum(hist))
        # Pixels whose luminance shifted >= 12/255 count as changed
        changed = sum(hist[12:])
        pct = (changed * 100.0) / total
        return round(pct, 2), round(mean_delta, 2)
    except Exception:
        return 0.0, 0.0
