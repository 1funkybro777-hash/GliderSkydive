"""
Mathematically exact parametric geometric & complex scene drawing generators.
Shared between the click-through desktop overlay (QPainter) and real mouse
drawing inside MS Paint / Whiteboard / browser canvas apps.
"""

from __future__ import annotations

import math
from typing import List, Tuple

Point = Tuple[float, float]
Stroke = List[Point]

BUILT_IN_NAMES = {
    "circle", "oval", "ellipse", "square", "rect", "rectangle", "box",
    "triangle", "diamond", "rhombus", "pentagon", "hexagon", "star", "heart",
    "spiral", "wave", "zigzag", "checkmark", "tick", "check", "cross", "x",
    "plus", "smiley", "smile", "face", "sun", "flower", "arrow", "line",
    "house", "home", "tree", "car", "cat", "fish", "stickman", "person",
    "rocket", "mountain", "scenery", "landscape", "butterfly", "umbrella",
    "cloud", "moon", "crescent",
}


def has_built_in(name: str) -> bool:
    return name.strip().lower() in BUILT_IN_NAMES


def generate_strokes(
    shape_name: str,
    cx: float,
    cy: float,
    radius_x: float,
    radius_y: float | None = None,
) -> List[Stroke]:
    rx = max(12.0, float(radius_x))
    ry = max(12.0, float(radius_x if radius_y is None else radius_y))
    r = min(rx, ry)
    key = shape_name.strip().lower()

    if key == "circle":
        return [ellipse(cx, cy, r, r, 64)]
    if key in ("oval", "ellipse"):
        return [ellipse(cx, cy, rx, ry, 64)]
    if key == "square":
        return [rectangle(cx - r, cy - r, cx + r, cy + r)]
    if key in ("rect", "rectangle", "box"):
        return [rectangle(cx - rx, cy - ry, cx + rx, cy + ry)]
    if key == "triangle":
        return [polygon(cx, cy, rx, ry, 3)]
    if key in ("diamond", "rhombus"):
        return [polygon(cx, cy, rx, ry, 4)]
    if key == "pentagon":
        return [polygon(cx, cy, rx, ry, 5)]
    if key == "hexagon":
        return [polygon(cx, cy, rx, ry, 6)]
    if key == "star":
        return [star(cx, cy, rx, ry, 5)]
    if key == "heart":
        return [heart(cx, cy, rx, ry, 72)]
    if key == "spiral":
        return [spiral(cx, cy, r, 3.0, 80)]
    if key == "wave":
        return [wave(cx - rx, cx + rx, cy, ry * 0.65, 2.0, 56)]
    if key == "zigzag":
        return [zigzag(cx - rx, cx + rx, cy, ry * 0.65, 4)]
    if key in ("checkmark", "tick", "check"):
        return [[(cx - rx * 0.75, cy + ry * 0.05), (cx - rx * 0.18, cy + ry * 0.65), (cx + rx * 0.8, cy - ry * 0.62)]]
    if key in ("cross", "x"):
        return [
            [(cx - rx * 0.7, cy - ry * 0.7), (cx + rx * 0.7, cy + ry * 0.7)],
            [(cx + rx * 0.7, cy - ry * 0.7), (cx - rx * 0.7, cy + ry * 0.7)],
        ]
    if key == "plus":
        return [
            [(cx - rx * 0.75, cy), (cx + rx * 0.75, cy)],
            [(cx, cy - ry * 0.75), (cx, cy + ry * 0.75)],
        ]
    if key in ("smiley", "smile", "face"):
        return _smiley(cx, cy, r)
    if key == "sun":
        return _sun(cx, cy, r)
    if key == "flower":
        return _flower(cx, cy, r)
    if key == "arrow":
        return _arrow(cx - rx, cy, cx + rx, cy, r * 0.45)
    if key == "line":
        return [[(cx - rx, cy), (cx + rx, cy)]]
    if key in ("house", "home"):
        return _house(cx, cy, r)
    if key == "tree":
        return _tree(cx, cy, r)
    if key == "car":
        return _car(cx, cy, rx, ry)
    if key == "cat":
        return _cat(cx, cy, r)
    if key == "fish":
        return _fish(cx, cy, rx, ry)
    if key in ("stickman", "person"):
        return _stickman(cx, cy, r)
    if key == "rocket":
        return _rocket(cx, cy, r)
    if key in ("mountain", "scenery", "landscape"):
        return _scenery(cx, cy, rx, ry)
    if key == "butterfly":
        return _butterfly(cx, cy, r)
    if key == "umbrella":
        return _umbrella(cx, cy, r)
    if key == "cloud":
        return _cloud(cx, cy, rx, ry)
    if key in ("moon", "crescent"):
        return _moon(cx, cy, r)
    return [ellipse(cx, cy, r, r, 64)]


def ellipse(cx: float, cy: float, rx: float, ry: float, segments: int = 64, start_deg: float = 0.0, sweep_deg: float = 360.0) -> Stroke:
    start = math.radians(start_deg)
    sweep = math.radians(sweep_deg)
    return [(cx + rx * math.cos(start + sweep * i / segments), cy + ry * math.sin(start + sweep * i / segments)) for i in range(segments + 1)]


def rectangle(left: float, top: float, right: float, bottom: float) -> Stroke:
    return [(left, top), (right, top), (right, bottom), (left, bottom), (left, top)]


def polygon(cx: float, cy: float, rx: float, ry: float, sides: int, start_angle: float = -math.pi / 2) -> Stroke:
    return [(cx + rx * math.cos(start_angle + 2 * math.pi * i / sides), cy + ry * math.sin(start_angle + 2 * math.pi * i / sides)) for i in range(sides + 1)]


def star(cx: float, cy: float, rx: float, ry: float, points: int = 5) -> Stroke:
    total = points * 2
    out: Stroke = []
    for i in range(total + 1):
        scale = 1.0 if i % 2 == 0 else 0.42
        ang = -math.pi / 2 + 2 * math.pi * i / total
        out.append((cx + rx * scale * math.cos(ang), cy + ry * scale * math.sin(ang)))
    return out


def heart(cx: float, cy: float, rx: float, ry: float, segments: int = 72) -> Stroke:
    out: Stroke = []
    for i in range(segments + 1):
        t = 2 * math.pi * i / segments
        hx = 16.0 * (math.sin(t) ** 3)
        hy = -(13.0 * math.cos(t) - 5.0 * math.cos(2 * t) - 2.0 * math.cos(3 * t) - math.cos(4 * t))
        out.append((cx + (hx / 16.0) * rx, cy + (hy / 16.0) * ry))
    return out


def spiral(cx: float, cy: float, max_r: float, turns: float = 3.0, segments: int = 80) -> Stroke:
    out: Stroke = []
    for i in range(segments + 1):
        f = i / segments
        ang = f * turns * 2 * math.pi
        rr = max_r * f
        out.append((cx + rr * math.cos(ang), cy + rr * math.sin(ang)))
    return out


def wave(x_start: float, x_end: float, cy: float, amp: float, cycles: float = 2.0, segments: int = 56) -> Stroke:
    return [(x_start + (x_end - x_start) * (i / segments), cy + amp * math.sin((i / segments) * cycles * 2 * math.pi)) for i in range(segments + 1)]


def zigzag(x_start: float, x_end: float, cy: float, amp: float, peaks: int = 4) -> Stroke:
    total = peaks * 2
    out: Stroke = []
    for i in range(total + 1):
        x = x_start + (x_end - x_start) * (i / total)
        y = cy if i in (0, total) else (cy - amp if i % 2 == 1 else cy + amp)
        out.append((x, y))
    return out


def _smiley(cx: float, cy: float, r: float) -> List[Stroke]:
    eye_r = max(5.0, r * 0.11)
    return [
        ellipse(cx, cy, r, r, 64),
        ellipse(cx - r * 0.34, cy - r * 0.25, eye_r, eye_r, 16),
        ellipse(cx + r * 0.34, cy - r * 0.25, eye_r, eye_r, 16),
        ellipse(cx, cy + r * 0.05, r * 0.56, r * 0.45, 28, 25.0, 130.0),
    ]


def _sun(cx: float, cy: float, r: float) -> List[Stroke]:
    strokes = [ellipse(cx, cy, r * 0.48, r * 0.48, 48)]
    for i in range(8):
        ang = 2 * math.pi * i / 8
        strokes.append([(cx + r * 0.62 * math.cos(ang), cy + r * 0.62 * math.sin(ang)), (cx + r * 0.98 * math.cos(ang), cy + r * 0.98 * math.sin(ang))])
    return strokes


def _flower(cx: float, cy: float, r: float) -> List[Stroke]:
    strokes = [ellipse(cx + r * 0.52 * math.cos(2 * math.pi * i / 6), cy + r * 0.52 * math.sin(2 * math.pi * i / 6), r * 0.32, r * 0.32, 24) for i in range(6)]
    strokes.append(ellipse(cx, cy, r * 0.22, r * 0.22, 24))
    return strokes


def _arrow(x1: float, y1: float, x2: float, y2: float, head_len: float) -> List[Stroke]:
    ang = math.atan2(y2 - y1, x2 - x1)
    wing = math.radians(30.0)
    return [
        [(x1, y1), (x2, y2)],
        [
            (x2 - head_len * math.cos(ang - wing), y2 - head_len * math.sin(ang - wing)),
            (x2, y2),
            (x2 - head_len * math.cos(ang + wing), y2 - head_len * math.sin(ang + wing)),
        ],
    ]


def _house(cx: float, cy: float, r: float) -> List[Stroke]:
    return [
        rectangle(cx - r * 0.72, cy - r * 0.08, cx + r * 0.72, cy + r * 0.85),
        [(cx - r * 0.90, cy - r * 0.05), (cx, cy - r * 0.88), (cx + r * 0.90, cy - r * 0.05)],
        [(cx + r * 0.38, cy - r * 0.52), (cx + r * 0.38, cy - r * 0.85), (cx + r * 0.58, cy - r * 0.85), (cx + r * 0.58, cy - r * 0.34)],
        rectangle(cx - r * 0.16, cy + r * 0.28, cx + r * 0.16, cy + r * 0.85),
        rectangle(cx - r * 0.58, cy + r * 0.12, cx - r * 0.28, cy + r * 0.42),
        [(cx - r * 0.43, cy + r * 0.12), (cx - r * 0.43, cy + r * 0.42)],
        [(cx - r * 0.58, cy + r * 0.27), (cx - r * 0.28, cy + r * 0.27)],
        rectangle(cx + r * 0.28, cy + r * 0.12, cx + r * 0.58, cy + r * 0.42),
        [(cx + r * 0.43, cy + r * 0.12), (cx + r * 0.43, cy + r * 0.42)],
        [(cx + r * 0.28, cy + r * 0.27), (cx + r * 0.58, cy + r * 0.27)],
    ]


def _tree(cx: float, cy: float, r: float) -> List[Stroke]:
    return [
        [(cx - r * 0.14, cy + r * 0.90), (cx - r * 0.10, cy + r * 0.12)],
        [(cx + r * 0.14, cy + r * 0.90), (cx + r * 0.10, cy + r * 0.12)],
        ellipse(cx, cy - r * 0.36, r * 0.42, r * 0.40, 32),
        ellipse(cx - r * 0.38, cy - r * 0.05, r * 0.34, r * 0.32, 28),
        ellipse(cx + r * 0.38, cy - r * 0.05, r * 0.34, r * 0.32, 28),
    ]


def _car(cx: float, cy: float, rx: float, ry: float) -> List[Stroke]:
    h = ry * 0.72
    wheel_r = min(rx, ry) * 0.24
    wy = cy + h * 0.42
    return [
        [
            (cx - rx * 0.92, wy), (cx - rx * 0.92, cy - h * 0.08), (cx - rx * 0.62, cy - h * 0.16),
            (cx - rx * 0.35, cy - h * 0.72), (cx + rx * 0.38, cy - h * 0.72), (cx + rx * 0.66, cy - h * 0.16),
            (cx + rx * 0.94, cy - h * 0.04), (cx + rx * 0.94, wy), (cx - rx * 0.92, wy),
        ],
        [(cx, cy - h * 0.70), (cx, cy - h * 0.14)],
        ellipse(cx - rx * 0.50, wy, wheel_r, wheel_r, 32),
        ellipse(cx + rx * 0.50, wy, wheel_r, wheel_r, 32),
    ]


def _cat(cx: float, cy: float, r: float) -> List[Stroke]:
    hy = cy - r * 0.26
    hr = r * 0.42
    return [
        ellipse(cx, hy, hr, hr * 0.90, 48),
        [(cx - hr * 0.78, hy - hr * 0.45), (cx - hr * 0.55, hy - hr * 1.40), (cx - hr * 0.12, hy - hr * 0.85)],
        [(cx + hr * 0.78, hy - hr * 0.45), (cx + hr * 0.55, hy - hr * 1.40), (cx + hr * 0.12, hy - hr * 0.85)],
        ellipse(cx - hr * 0.35, hy - hr * 0.10, hr * 0.11, hr * 0.11, 14),
        ellipse(cx + hr * 0.35, hy - hr * 0.10, hr * 0.11, hr * 0.11, 14),
        [(cx - hr * 0.48, hy + hr * 0.18), (cx - hr * 1.25, hy + hr * 0.08)],
        [(cx - hr * 0.48, hy + hr * 0.30), (cx - hr * 1.22, hy + hr * 0.42)],
        [(cx + hr * 0.48, hy + hr * 0.18), (cx + hr * 1.25, hy + hr * 0.08)],
        [(cx + hr * 0.48, hy + hr * 0.30), (cx + hr * 1.22, hy + hr * 0.42)],
        ellipse(cx, hy + hr * 0.20, hr * 0.28, hr * 0.20, 16, 20.0, 140.0),
        ellipse(cx, cy + r * 0.46, r * 0.44, r * 0.44, 40),
        [(cx + r * 0.42, cy + r * 0.72), (cx + r * 0.85, cy + r * 0.65), (cx + r * 0.92, cy + r * 0.28), (cx + r * 0.76, cy + r * 0.12)],
    ]


def _fish(cx: float, cy: float, rx: float, ry: float) -> List[Stroke]:
    return [
        ellipse(cx - rx * 0.12, cy, rx * 0.68, ry * 0.45, 48),
        [(cx + rx * 0.54, cy), (cx + rx * 0.96, cy - ry * 0.42), (cx + rx * 0.88, cy), (cx + rx * 0.96, cy + ry * 0.42), (cx + rx * 0.54, cy)],
        ellipse(cx - rx * 0.50, cy - ry * 0.10, min(rx, ry) * 0.08, min(rx, ry) * 0.08, 14),
    ]


def _stickman(cx: float, cy: float, r: float) -> List[Stroke]:
    return [
        ellipse(cx, cy - r * 0.58, r * 0.28, r * 0.28, 32),
        ellipse(cx, cy - r * 0.54, r * 0.14, r * 0.11, 14, 25.0, 130.0),
        [(cx, cy - r * 0.30), (cx, cy + r * 0.35)],
        [(cx - r * 0.48, cy - r * 0.05), (cx, cy - r * 0.18), (cx + r * 0.48, cy - r * 0.05)],
        [(cx - r * 0.36, cy + r * 0.92), (cx, cy + r * 0.35), (cx + r * 0.36, cy + r * 0.92)],
    ]


def _rocket(cx: float, cy: float, r: float) -> List[Stroke]:
    return [
        [(cx, cy - r * 0.95), (cx + r * 0.30, cy - r * 0.40), (cx + r * 0.30, cy + r * 0.42), (cx - r * 0.30, cy + r * 0.42), (cx - r * 0.30, cy - r * 0.40), (cx, cy - r * 0.95)],
        [(cx - r * 0.30, cy + r * 0.10), (cx - r * 0.62, cy + r * 0.56), (cx - r * 0.30, cy + r * 0.42)],
        [(cx + r * 0.30, cy + r * 0.10), (cx + r * 0.62, cy + r * 0.56), (cx + r * 0.30, cy + r * 0.42)],
        ellipse(cx, cy - r * 0.12, r * 0.14, r * 0.14, 24),
        [(cx - r * 0.18, cy + r * 0.42), (cx, cy + r * 0.92), (cx + r * 0.18, cy + r * 0.42)],
    ]


def _scenery(cx: float, cy: float, rx: float, ry: float) -> List[Stroke]:
    return [
        [(cx - rx * 0.95, cy + ry * 0.42), (cx - rx * 0.35, cy - ry * 0.48), (cx + rx * 0.15, cy + ry * 0.42), (cx + rx * 0.52, cy - ry * 0.25), (cx + rx * 0.95, cy + ry * 0.42)],
        ellipse(cx + rx * 0.16, cy - ry * 0.62, min(rx, ry) * 0.18, min(rx, ry) * 0.18, 28),
        [(cx - rx * 0.65, cy - ry * 0.62), (cx - rx * 0.55, cy - ry * 0.52), (cx - rx * 0.45, cy - ry * 0.62)],
        [(cx - rx * 0.32, cy - ry * 0.72), (cx - rx * 0.24, cy - ry * 0.64), (cx - rx * 0.16, cy - ry * 0.72)],
        wave(cx - rx * 0.90, cx + rx * 0.90, cy + ry * 0.68, ry * 0.09, 3.0, 36),
    ]


def _butterfly(cx: float, cy: float, r: float) -> List[Stroke]:
    return [
        ellipse(cx, cy, r * 0.10, r * 0.52, 24),
        ellipse(cx - r * 0.46, cy - r * 0.22, r * 0.44, r * 0.34, 28),
        ellipse(cx + r * 0.46, cy - r * 0.22, r * 0.44, r * 0.34, 28),
        ellipse(cx - r * 0.38, cy + r * 0.30, r * 0.32, r * 0.26, 24),
        ellipse(cx + r * 0.38, cy + r * 0.30, r * 0.32, r * 0.26, 24),
        [(cx - r * 0.04, cy - r * 0.50), (cx - r * 0.28, cy - r * 0.85)],
        [(cx + r * 0.04, cy - r * 0.50), (cx + r * 0.28, cy - r * 0.85)],
    ]


def _umbrella(cx: float, cy: float, r: float) -> List[Stroke]:
    return [
        ellipse(cx, cy - r * 0.05, r * 0.82, r * 0.62, 36, 180.0, 180.0),
        [(cx - r * 0.82, cy - r * 0.05), (cx + r * 0.82, cy - r * 0.05)],
        [(cx, cy - r * 0.05), (cx, cy + r * 0.72)],
        ellipse(cx - r * 0.14, cy + r * 0.72, r * 0.14, r * 0.14, 16, 0.0, 180.0),
    ]


def _cloud(cx: float, cy: float, rx: float, ry: float) -> List[Stroke]:
    return [
        ellipse(cx - rx * 0.42, cy + ry * 0.05, rx * 0.36, ry * 0.34, 24, 120.0, 190.0),
        ellipse(cx, cy - ry * 0.18, rx * 0.42, ry * 0.38, 28, 190.0, 160.0),
        ellipse(cx + rx * 0.42, cy + ry * 0.05, rx * 0.36, ry * 0.34, 24, 230.0, 190.0),
        [(cx - rx * 0.60, cy + ry * 0.36), (cx + rx * 0.60, cy + ry * 0.36)],
    ]


def _moon(cx: float, cy: float, r: float) -> List[Stroke]:
    return [
        ellipse(cx, cy, r * 0.80, r * 0.80, 36, -60.0, 300.0),
        ellipse(cx + r * 0.32, cy - r * 0.08, r * 0.62, r * 0.66, 32, 120.0, 180.0),
    ]
