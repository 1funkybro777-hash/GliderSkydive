"""
Drawing Super-Plugin for Glider Desktop:
  1. Catmull-Rom cubic spline smoothing (turns jagged polylines into silky artist curves)
  2. Single-line vector stroke font writer (writes English letters, digits & punctuation in Paint)
  3. 20+ extra high-precision vector templates (bicycle, clock, crown, cake, laptop, phone,
     airplane, boat, robot, lightning, music_note, cup, globe, key, gift, trophy, gem, dog,
     bird, leaf) + parametric generators (mandala, spirograph, flowchart).
"""

from __future__ import annotations

import math
from typing import Dict, List, Optional, Tuple

Point = Tuple[float, float]
Stroke = List[Point]

EXTRA_NAMES = {
    "bicycle", "bike", "cycle", "clock", "watch", "crown", "cake", "laptop",
    "phone", "mobile", "airplane", "plane", "boat", "ship", "robot", "lightning",
    "bolt", "music_note", "music", "note", "cup", "coffee", "mug", "globe",
    "earth", "key", "gift", "present", "trophy", "gem", "diamond_gem", "dog",
    "puppy", "bird", "leaf", "mandala", "spirograph", "flowchart", "diagram",
}


def has_extra(name: str) -> bool:
    return name.strip().lower() in EXTRA_NAMES


def smooth_stroke(points: Stroke, samples_per_seg: int = 4) -> Stroke:
    """Centripetal Catmull-Rom spline smoothing preserving endpoints cleanly."""
    if len(points) < 3:
        return list(points)
    out: Stroke = [points[0]]
    pts = [points[0]] + list(points) + [points[-1]]
    for i in range(1, len(pts) - 2):
        p0, p1, p2, p3 = pts[i - 1], pts[i], pts[i + 1], pts[i + 2]
        for s in range(1, samples_per_seg + 1):
            t = s / float(samples_per_seg)
            t2 = t * t
            t3 = t2 * t
            x = 0.5 * (
                (2.0 * p1[0])
                + (-p0[0] + p2[0]) * t
                + (2.0 * p0[0] - 5.0 * p1[0] + 4.0 * p2[0] - p3[0]) * t2
                + (-p0[0] + 3.0 * p1[0] - 3.0 * p2[0] + p3[0]) * t3
            )
            y = 0.5 * (
                (2.0 * p1[1])
                + (-p0[1] + p2[1]) * t
                + (2.0 * p0[1] - 5.0 * p1[1] + 4.0 * p2[1] - p3[1]) * t2
                + (-p0[1] + 3.0 * p1[1] - 3.0 * p2[1] + p3[1]) * t3
            )
            out.append((x, y))
    return out


def smooth_strokes(strokes: List[Stroke], samples_per_seg: int = 4) -> List[Stroke]:
    return [smooth_stroke(s, samples_per_seg) if len(s) >= 3 else s for s in strokes]


def _ellipse(cx: float, cy: float, rx: float, ry: float, n: int = 48, start_deg: float = 0.0, sweep_deg: float = 360.0) -> Stroke:
    a0 = math.radians(start_deg)
    sw = math.radians(sweep_deg)
    return [(cx + rx * math.cos(a0 + sw * i / n), cy + ry * math.sin(a0 + sw * i / n)) for i in range(n + 1)]


def _rect(l: float, t: float, r: float, b: float) -> Stroke:
    return [(l, t), (r, t), (r, b), (l, b), (l, t)]


def _arrow(x1: float, y1: float, x2: float, y2: float, head: float) -> List[Stroke]:
    ang = math.atan2(y2 - y1, x2 - x1)
    a1 = ang + math.radians(150)
    a2 = ang - math.radians(150)
    return [
        [(x1, y1), (x2, y2)],
        [(x2 + head * math.cos(a1), y2 + head * math.sin(a1)), (x2, y2), (x2 + head * math.cos(a2), y2 + head * math.sin(a2))],
    ]


def generate_extra(name: str, cx: float, cy: float, rx: float, ry: Optional[float] = None) -> List[Stroke]:
    rx = max(16.0, float(rx))
    ry = max(16.0, float(rx if ry is None else ry))
    r = min(rx, ry)
    k = name.strip().lower()

    if k in ("bicycle", "bike", "cycle"):
        wr = r * 0.36
        lx, rxw, wy = cx - r * 0.62, cx + r * 0.62, cy + r * 0.28
        return [
            _ellipse(lx, wy, wr, wr, 40),
            _ellipse(rxw, wy, wr, wr, 40),
            [(lx, wy), (cx - r * 0.05, wy), (cx - r * 0.28, cy - r * 0.22), (lx, wy)],
            [(cx - r * 0.05, wy), (cx + r * 0.36, cy - r * 0.22), (cx - r * 0.28, cy - r * 0.22)],
            [(rxw, wy), (cx + r * 0.32, cy - r * 0.42), (cx + r * 0.52, cy - r * 0.45)],
            [(cx - r * 0.38, cy - r * 0.26), (cx - r * 0.16, cy - r * 0.26)],
        ]
    if k in ("clock", "watch"):
        strokes = [_ellipse(cx, cy, r * 0.9, r * 0.9, 64)]
        for i in range(12):
            a = math.radians(i * 30 - 90)
            strokes.append([(cx + r * 0.72 * math.cos(a), cy + r * 0.72 * math.sin(a)), (cx + r * 0.86 * math.cos(a), cy + r * 0.86 * math.sin(a))])
        strokes.append([(cx, cy), (cx + r * 0.0, cy - r * 0.58)])
        strokes.append([(cx, cy), (cx + r * 0.42, cy + r * 0.12)])
        return strokes
    if k == "crown":
        return [
            [(cx - r * 0.85, cy + r * 0.5), (cx - r * 0.85, cy - r * 0.25), (cx - r * 0.4, cy + r * 0.12),
             (cx, cy - r * 0.55), (cx + r * 0.4, cy + r * 0.12), (cx + r * 0.85, cy - r * 0.25),
             (cx + r * 0.85, cy + r * 0.5), (cx - r * 0.85, cy + r * 0.5)],
            [(cx - r * 0.85, cy + r * 0.32), (cx + r * 0.85, cy + r * 0.32)],
            _ellipse(cx, cy - r * 0.62, r * 0.08, r * 0.08, 16),
        ]
    if k == "cake":
        return [
            _rect(cx - r * 0.75, cy + r * 0.05, cx + r * 0.75, cy + r * 0.68),
            _rect(cx - r * 0.52, cy - r * 0.38, cx + r * 0.52, cy + r * 0.05),
            [(cx, cy - r * 0.38), (cx, cy - r * 0.72)],
            _ellipse(cx, cy - r * 0.82, r * 0.08, r * 0.12, 16),
            smooth_stroke([(cx - r * 0.75, cy + r * 0.22), (cx - r * 0.45, cy + r * 0.36), (cx - r * 0.15, cy + r * 0.22), (cx + r * 0.15, cy + r * 0.36), (cx + r * 0.45, cy + r * 0.22), (cx + r * 0.75, cy + r * 0.34)]),
        ]
    if k == "laptop":
        return [
            _rect(cx - r * 0.68, cy - r * 0.55, cx + r * 0.68, cy + r * 0.25),
            _rect(cx - r * 0.58, cy - r * 0.45, cx + r * 0.58, cy + r * 0.15),
            [(cx - r * 0.68, cy + r * 0.25), (cx - r * 0.9, cy + r * 0.58), (cx + r * 0.9, cy + r * 0.58), (cx + r * 0.68, cy + r * 0.25)],
        ]
    if k in ("phone", "mobile"):
        return [
            _rect(cx - r * 0.42, cy - r * 0.82, cx + r * 0.42, cy + r * 0.82),
            _rect(cx - r * 0.34, cy - r * 0.65, cx + r * 0.34, cy + r * 0.55),
            _ellipse(cx, cy + r * 0.68, r * 0.07, r * 0.07, 16),
            [(cx - r * 0.12, cy - r * 0.74), (cx + r * 0.12, cy - r * 0.74)],
        ]
    if k in ("airplane", "plane"):
        return [
            [(cx - r * 0.88, cy), (cx + r * 0.88, cy)],
            [(cx - r * 0.15, cy), (cx - r * 0.52, cy - r * 0.72), (cx + r * 0.18, cy)],
            [(cx - r * 0.15, cy), (cx - r * 0.52, cy + r * 0.72), (cx + r * 0.18, cy)],
            [(cx - r * 0.7, cy), (cx - r * 0.9, cy - r * 0.36), (cx - r * 0.52, cy)],
            [(cx - r * 0.7, cy), (cx - r * 0.9, cy + r * 0.36), (cx - r * 0.52, cy)],
        ]
    if k in ("boat", "ship"):
        return [
            [(cx - r * 0.85, cy + r * 0.15), (cx + r * 0.85, cy + r * 0.15), (cx + r * 0.55, cy + r * 0.62), (cx - r * 0.55, cy + r * 0.62), (cx - r * 0.85, cy + r * 0.15)],
            [(cx, cy + r * 0.15), (cx, cy - r * 0.78)],
            [(cx, cy - r * 0.74), (cx + r * 0.58, cy + r * 0.04), (cx, cy + r * 0.04)],
            [(cx - r * 0.95, cy + r * 0.72), (cx - r * 0.45, cy + r * 0.66), (cx, cy + r * 0.76), (cx + r * 0.45, cy + r * 0.66), (cx + r * 0.95, cy + r * 0.72)],
        ]
    if k == "robot":
        return [
            _rect(cx - r * 0.48, cy - r * 0.72, cx + r * 0.48, cy - r * 0.15),
            [(cx, cy - r * 0.72), (cx, cy - r * 0.9)],
            _ellipse(cx, cy - r * 0.95, r * 0.06, r * 0.06, 12),
            _ellipse(cx - r * 0.2, cy - r * 0.48, r * 0.09, r * 0.09, 14),
            _ellipse(cx + r * 0.2, cy - r * 0.48, r * 0.09, r * 0.09, 14),
            [(cx - r * 0.2, cy - r * 0.26), (cx + r * 0.2, cy - r * 0.26)],
            _rect(cx - r * 0.55, cy - r * 0.1, cx + r * 0.55, cy + r * 0.58),
            [(cx - r * 0.55, cy + r * 0.05), (cx - r * 0.85, cy + r * 0.35)],
            [(cx + r * 0.55, cy + r * 0.05), (cx + r * 0.85, cy + r * 0.35)],
            [(cx - r * 0.26, cy + r * 0.58), (cx - r * 0.26, cy + r * 0.92)],
            [(cx + r * 0.26, cy + r * 0.58), (cx + r * 0.26, cy + r * 0.92)],
        ]
    if k in ("lightning", "bolt"):
        return [[(cx + r * 0.18, cy - r * 0.88), (cx - r * 0.42, cy + r * 0.05), (cx + r * 0.06, cy + r * 0.05), (cx - r * 0.22, cy + r * 0.88), (cx + r * 0.48, cy - r * 0.12), (cx + r * 0.02, cy - r * 0.12), (cx + r * 0.18, cy - r * 0.88)]]
    if k in ("music_note", "music", "note"):
        return [
            _ellipse(cx - r * 0.35, cy + r * 0.52, r * 0.22, r * 0.16, 28),
            _ellipse(cx + r * 0.35, cy + r * 0.38, r * 0.22, r * 0.16, 28),
            [(cx - r * 0.13, cy + r * 0.52), (cx - r * 0.13, cy - r * 0.62), (cx + r * 0.57, cy - r * 0.78), (cx + r * 0.57, cy + r * 0.38)],
            [(cx - r * 0.13, cy - r * 0.4), (cx + r * 0.57, cy - r * 0.56)],
        ]
    if k in ("cup", "coffee", "mug"):
        return [
            [(cx - r * 0.58, cy - r * 0.28), (cx - r * 0.48, cy + r * 0.62), (cx + r * 0.42, cy + r * 0.62), (cx + r * 0.52, cy - r * 0.28), (cx - r * 0.58, cy - r * 0.28)],
            _ellipse(cx + r * 0.52, cy + r * 0.12, r * 0.28, r * 0.24, 24, -85, 175),
            smooth_stroke([(cx - r * 0.22, cy - r * 0.42), (cx - r * 0.3, cy - r * 0.64), (cx - r * 0.15, cy - r * 0.82)]),
            smooth_stroke([(cx + r * 0.14, cy - r * 0.42), (cx + r * 0.06, cy - r * 0.64), (cx + r * 0.2, cy - r * 0.82)]),
        ]
    if k in ("globe", "earth"):
        return [
            _ellipse(cx, cy, r * 0.85, r * 0.85, 64),
            _ellipse(cx, cy, r * 0.42, r * 0.85, 48),
            [(cx - r * 0.85, cy), (cx + r * 0.85, cy)],
            _ellipse(cx, cy - r * 0.35, r * 0.76, r * 0.14, 32, 0, 180),
            _ellipse(cx, cy + r * 0.35, r * 0.76, r * 0.14, 32, 180, 180),
        ]
    if k == "key":
        return [
            _ellipse(cx - r * 0.45, cy, r * 0.36, r * 0.36, 36),
            _ellipse(cx - r * 0.52, cy, r * 0.12, r * 0.12, 18),
            [(cx - r * 0.09, cy), (cx + r * 0.88, cy)],
            [(cx + r * 0.55, cy), (cx + r * 0.55, cy + r * 0.3)],
            [(cx + r * 0.78, cy), (cx + r * 0.78, cy + r * 0.24)],
        ]
    if k in ("gift", "present"):
        return [
            _rect(cx - r * 0.68, cy - r * 0.3, cx + r * 0.68, cy + r * 0.72),
            _rect(cx - r * 0.76, cy - r * 0.52, cx + r * 0.76, cy - r * 0.28),
            [(cx, cy - r * 0.52), (cx, cy + r * 0.72)],
            _ellipse(cx - r * 0.24, cy - r * 0.68, r * 0.24, r * 0.16, 24),
            _ellipse(cx + r * 0.24, cy - r * 0.68, r * 0.24, r * 0.16, 24),
        ]
    if k == "trophy":
        return [
            [(cx - r * 0.52, cy - r * 0.72), (cx + r * 0.52, cy - r * 0.72), (cx + r * 0.36, cy + r * 0.08), (cx - r * 0.36, cy + r * 0.08), (cx - r * 0.52, cy - r * 0.72)],
            _ellipse(cx - r * 0.5, cy - r * 0.4, r * 0.26, r * 0.22, 20, 95, 175),
            _ellipse(cx + r * 0.5, cy - r * 0.4, r * 0.26, r * 0.22, 20, -85, 175),
            [(cx, cy + r * 0.08), (cx, cy + r * 0.54)],
            _rect(cx - r * 0.44, cy + r * 0.54, cx + r * 0.44, cy + r * 0.76),
        ]
    if k in ("gem", "diamond_gem"):
        return [
            [(cx - r * 0.48, cy - r * 0.58), (cx + r * 0.48, cy - r * 0.58), (cx + r * 0.85, cy - r * 0.12), (cx, cy + r * 0.82), (cx - r * 0.85, cy - r * 0.12), (cx - r * 0.48, cy - r * 0.58)],
            [(cx - r * 0.85, cy - r * 0.12), (cx + r * 0.85, cy - r * 0.12)],
            [(cx - r * 0.34, cy - r * 0.12), (cx, cy + r * 0.82), (cx + r * 0.34, cy - r * 0.12)],
            [(cx - r * 0.48, cy - r * 0.58), (cx - r * 0.34, cy - r * 0.12), (cx, cy - r * 0.58), (cx + r * 0.34, cy - r * 0.12), (cx + r * 0.48, cy - r * 0.58)],
        ]
    if k in ("dog", "puppy"):
        return [
            _ellipse(cx, cy, r * 0.58, r * 0.56, 48),
            _ellipse(cx - r * 0.62, cy - r * 0.05, r * 0.22, r * 0.45, 24),
            _ellipse(cx + r * 0.62, cy - r * 0.05, r * 0.22, r * 0.45, 24),
            _ellipse(cx - r * 0.22, cy - r * 0.16, r * 0.08, r * 0.08, 14),
            _ellipse(cx + r * 0.22, cy - r * 0.16, r * 0.08, r * 0.08, 14),
            _ellipse(cx, cy + r * 0.12, r * 0.12, r * 0.09, 16),
            _ellipse(cx - r * 0.14, cy + r * 0.24, r * 0.14, r * 0.14, 14, 10, 160),
            _ellipse(cx + r * 0.14, cy + r * 0.24, r * 0.14, r * 0.14, 14, 10, 160),
        ]
    if k == "bird":
        return [
            _ellipse(cx, cy + r * 0.1, r * 0.52, r * 0.36, 40),
            _ellipse(cx + r * 0.48, cy - r * 0.25, r * 0.24, r * 0.24, 28),
            [(cx + r * 0.72, cy - r * 0.28), (cx + r * 0.96, cy - r * 0.2), (cx + r * 0.7, cy - r * 0.14)],
            _ellipse(cx + r * 0.54, cy - r * 0.3, r * 0.04, r * 0.04, 10),
            [(cx - r * 0.48, cy + r * 0.06), (cx - r * 0.88, cy - r * 0.24), (cx - r * 0.76, cy + r * 0.18), (cx - r * 0.48, cy + r * 0.06)],
            smooth_stroke([(cx - r * 0.12, cy + r * 0.08), (cx + r * 0.1, cy - r * 0.14), (cx + r * 0.26, cy + r * 0.12)]),
            [(cx - r * 0.12, cy + r * 0.44), (cx - r * 0.16, cy + r * 0.74)],
            [(cx + r * 0.14, cy + r * 0.44), (cx + r * 0.12, cy + r * 0.74)],
        ]
    if k == "leaf":
        return [
            smooth_stroke([(cx - r * 0.65, cy + r * 0.65), (cx - r * 0.55, cy - r * 0.22), (cx + r * 0.65, cy - r * 0.68)]),
            smooth_stroke([(cx - r * 0.65, cy + r * 0.65), (cx + r * 0.28, cy + r * 0.5), (cx + r * 0.65, cy - r * 0.68)]),
            [(cx - r * 0.65, cy + r * 0.65), (cx + r * 0.55, cy - r * 0.55)],
            [(cx - r * 0.15, cy + r * 0.15), (cx - r * 0.22, cy - r * 0.2)],
            [(cx - r * 0.15, cy + r * 0.15), (cx + r * 0.2, cy + r * 0.12)],
        ]
    if k == "mandala":
        return mandala(cx, cy, r)
    if k == "spirograph":
        return spirograph(cx, cy, r)
    if k in ("flowchart", "diagram"):
        return flowchart(cx, cy, rx * 1.4, ry * 0.9)
    return [_ellipse(cx, cy, r * 0.8, r * 0.8, 64)]


def mandala(cx: float, cy: float, r: float, petals: int = 8) -> List[Stroke]:
    strokes = [_ellipse(cx, cy, r * 0.2, r * 0.2, 28), _ellipse(cx, cy, r * 0.56, r * 0.56, 48), _ellipse(cx, cy, r * 0.92, r * 0.92, 64)]
    for i in range(petals):
        a = 2.0 * math.pi * i / petals
        px = cx + r * 0.56 * math.cos(a)
        py = cy + r * 0.56 * math.sin(a)
        strokes.append(_ellipse(px, py, r * 0.24, r * 0.24, 24))
    return strokes


def spirograph(cx: float, cy: float, r: float) -> List[Stroke]:
    pts: Stroke = []
    R, sr, d = r * 0.62, r * 0.22, r * 0.36
    for i in range(220):
        t = i * 0.14
        x = cx + (R - sr) * math.cos(t) + d * math.cos(((R - sr) / sr) * t)
        y = cy + (R - sr) * math.sin(t) - d * math.sin(((R - sr) / sr) * t)
        pts.append((x, y))
    return [pts]


def flowchart(cx: float, cy: float, half_w: float, half_h: float) -> List[Stroke]:
    bw, bh = half_w * 0.44, half_h * 0.34
    lx, rx = cx - half_w * 0.55, cx + half_w * 0.55
    strokes = [
        _rect(lx - bw, cy - bh, lx + bw, cy + bh),
        _rect(cx - bw * 0.85, cy - bh, cx + bw * 0.85, cy + bh),
        _rect(rx - bw, cy - bh, rx + bw, cy + bh),
    ]
    strokes.extend(_arrow(lx + bw, cy, cx - bw * 0.85, cy, bh * 0.35))
    strokes.extend(_arrow(cx + bw * 0.85, cy, rx - bw, cy, bh * 0.35))
    return strokes


# Clean single-line uppercase vector stroke font (normalized 0..1 width x 0..1 height)
_GLYPHS: Dict[str, List[Stroke]] = {
    "A": [[(0, 1), (0.5, 0), (1, 1)], [(0.2, 0.65), (0.8, 0.65)]],
    "B": [[(0, 1), (0, 0), (0.75, 0), (0.95, 0.22), (0.75, 0.48), (0, 0.48)], [(0.75, 0.48), (1, 0.74), (0.75, 1), (0, 1)]],
    "C": [[(0.95, 0.2), (0.65, 0), (0.25, 0), (0, 0.25), (0, 0.75), (0.25, 1), (0.65, 1), (0.95, 0.8)]],
    "D": [[(0, 0), (0, 1), (0.58, 1), (0.95, 0.72), (0.95, 0.28), (0.58, 0), (0, 0)]],
    "E": [[(0.9, 0), (0, 0), (0, 1), (0.9, 1)], [(0, 0.5), (0.72, 0.5)]],
    "F": [[(0.9, 0), (0, 0), (0, 1)], [(0, 0.5), (0.72, 0.5)]],
    "G": [[(0.95, 0.2), (0.65, 0), (0.25, 0), (0, 0.25), (0, 0.75), (0.25, 1), (0.75, 1), (0.95, 0.78), (0.95, 0.52), (0.5, 0.52)]],
    "H": [[(0, 0), (0, 1)], [(0.95, 0), (0.95, 1)], [(0, 0.5), (0.95, 0.5)]],
    "I": [[(0.2, 0), (0.8, 0)], [(0.5, 0), (0.5, 1)], [(0.2, 1), (0.8, 1)]],
    "J": [[(0.85, 0), (0.85, 0.78), (0.6, 1), (0.25, 1), (0.05, 0.78)]],
    "K": [[(0, 0), (0, 1)], [(0.95, 0), (0, 0.54), (0.95, 1)]],
    "L": [[(0, 0), (0, 1), (0.9, 1)]],
    "M": [[(0, 1), (0, 0), (0.5, 0.58), (1, 0), (1, 1)]],
    "N": [[(0, 1), (0, 0), (0.95, 1), (0.95, 0)]],
    "O": [[(0.25, 0), (0.75, 0), (1, 0.28), (1, 0.72), (0.75, 1), (0.25, 1), (0, 0.72), (0, 0.28), (0.25, 0)]],
    "P": [[(0, 1), (0, 0), (0.75, 0), (0.95, 0.24), (0.75, 0.5), (0, 0.5)]],
    "Q": [[(0.25, 0), (0.75, 0), (1, 0.28), (1, 0.72), (0.75, 1), (0.25, 1), (0, 0.72), (0, 0.28), (0.25, 0)], [(0.58, 0.68), (1, 1.05)]],
    "R": [[(0, 1), (0, 0), (0.75, 0), (0.95, 0.24), (0.75, 0.5), (0, 0.5)], [(0.5, 0.5), (0.95, 1)]],
    "S": [[(0.95, 0.16), (0.7, 0), (0.25, 0), (0, 0.2), (0.22, 0.48), (0.75, 0.54), (1, 0.78), (0.75, 1), (0.25, 1), (0, 0.84)]],
    "T": [[(0, 0), (1, 0)], [(0.5, 0), (0.5, 1)]],
    "U": [[(0, 0), (0, 0.75), (0.25, 1), (0.75, 1), (1, 0.75), (1, 0)]],
    "V": [[(0, 0), (0.5, 1), (1, 0)]],
    "W": [[(0, 0), (0.22, 1), (0.5, 0.52), (0.78, 1), (1, 0)]],
    "X": [[(0, 0), (1, 1)], [(1, 0), (0, 1)]],
    "Y": [[(0, 0), (0.5, 0.52), (1, 0)], [(0.5, 0.52), (0.5, 1)]],
    "Z": [[(0, 0), (1, 0), (0, 1), (1, 1)]],
    "0": [[(0.25, 0), (0.75, 0), (1, 0.28), (1, 0.72), (0.75, 1), (0.25, 1), (0, 0.72), (0, 0.28), (0.25, 0)], [(0.15, 0.85), (0.85, 0.15)]],
    "1": [[(0.25, 0.22), (0.55, 0), (0.55, 1)], [(0.2, 1), (0.85, 1)]],
    "2": [[(0, 0.22), (0.28, 0), (0.75, 0), (0.95, 0.24), (0, 1), (1, 1)]],
    "3": [[(0, 0.15), (0.25, 0), (0.75, 0), (0.95, 0.25), (0.65, 0.48), (0.35, 0.48)], [(0.65, 0.48), (1, 0.74), (0.75, 1), (0.25, 1), (0, 0.85)]],
    "4": [[(0.75, 1), (0.75, 0), (0, 0.68), (1, 0.68)]],
    "5": [[(0.95, 0), (0.05, 0), (0.05, 0.46), (0.72, 0.46), (0.95, 0.72), (0.72, 1), (0.2, 1), (0, 0.84)]],
    "6": [[(0.9, 0.15), (0.65, 0), (0.25, 0), (0, 0.3), (0, 0.78), (0.25, 1), (0.75, 1), (0.95, 0.76), (0.75, 0.5), (0, 0.5)]],
    "7": [[(0, 0), (1, 0), (0.32, 1)]],
    "8": [[(0.25, 0), (0.75, 0), (0.95, 0.22), (0.75, 0.48), (0.25, 0.48), (0.05, 0.22), (0.25, 0)], [(0.25, 0.48), (0, 0.75), (0.25, 1), (0.75, 1), (1, 0.75), (0.75, 0.48)]],
    "9": [[(0.95, 0.5), (0.25, 0.5), (0, 0.24), (0.25, 0), (0.75, 0), (0.95, 0.24), (0.95, 0.76), (0.68, 1), (0.2, 1)]],
    "!": [[(0.5, 0), (0.5, 0.72)], [(0.5, 0.9), (0.5, 1)]],
    "?": [[(0.1, 0.2), (0.35, 0), (0.72, 0), (0.95, 0.24), (0.5, 0.55), (0.5, 0.72)], [(0.5, 0.9), (0.5, 1)]],
    "-": [[(0.15, 0.5), (0.85, 0.5)]],
    "+": [[(0.15, 0.5), (0.85, 0.5)], [(0.5, 0.2), (0.5, 0.8)]],
    ".": [[(0.45, 0.92), (0.55, 1)]],
    ":": [[(0.45, 0.28), (0.55, 0.34)], [(0.45, 0.82), (0.55, 0.88)]],
    "/": [[(0.1, 1), (0.9, 0)]],
}


def text_to_strokes(text: str, cx: float, cy: float, height: float = 90.0) -> List[Stroke]:
    """Converts text into clean drawable multi-stroke pixel coordinates centered at (cx, cy)."""
    clean = (text or "").upper().strip()
    if not clean:
        return []
    lines = clean.splitlines()[:4]
    char_h = max(24.0, min(220.0, float(height)))
    char_w = char_h * 0.58
    gap_x = char_h * 0.24
    line_h = char_h * 1.45

    out: List[Stroke] = []
    start_y = cy - ((len(lines) - 1) * line_h + char_h) * 0.5
    for li, line in enumerate(lines):
        total_w = len(line) * char_w + max(0, len(line) - 1) * gap_x
        x = cx - total_w * 0.5
        y = start_y + li * line_h
        for ch in line:
            glyph = _GLYPHS.get(ch)
            if glyph:
                for stroke in glyph:
                    out.append([(x + gx * char_w, y + gy * char_h) for gx, gy in stroke])
            x += char_w + gap_x
    return out
