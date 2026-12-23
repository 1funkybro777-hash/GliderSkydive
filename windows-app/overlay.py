"""
Clean floating Windows desktop overlay matching Glider Android's minimal design:
1. Full-screen transparent click-through QPainter canvas for crisp shapes, circles,
   arrows, Bezier curves, and callout badges over ANY Windows app.
2. Top-left clickable red live stop pill (● 00:00) — click to stop instantly.
3. Non-blocking gliding cursor + short status bubble (clamped inside monitor bounds).
"""

from __future__ import annotations

import math
from typing import List, Optional, Tuple

from PySide6.QtCore import QPointF, QRectF, Qt, QTimer, Signal
from PySide6.QtGui import QColor, QFont, QPainter, QPainterPath, QPen, QPolygonF
from PySide6.QtWidgets import QApplication, QLabel, QWidget

Stroke = List[Tuple[float, float]]

COLOR_MAP = {
    "red": "#FF453A",
    "blue": "#0088FF",
    "cobalt": "#005AE0",
    "green": "#10B981",
    "yellow": "#FACC15",
    "orange": "#FB923C",
    "purple": "#A855F7",
    "pink": "#EC4899",
    "white": "#FFFFFF",
    "cyan": "#06B6D4",
}


def _parse_color(raw: Optional[str]) -> QColor:
    if not raw:
        return QColor("#FF453A")
    key = raw.strip().lower()
    hex_str = COLOR_MAP.get(key, raw.strip())
    c = QColor(hex_str)
    return c if c.isValid() else QColor("#FF453A")


def _build_smooth_path(pts: Stroke) -> QPainterPath:
    path = QPainterPath()
    if not pts:
        return path
    path.moveTo(pts[0][0], pts[0][1])
    if len(pts) == 2:
        path.lineTo(pts[1][0], pts[1][1])
        return path
    for i in range(1, len(pts) - 1):
        mx = (pts[i][0] + pts[i + 1][0]) * 0.5
        my = (pts[i][1] + pts[i + 1][1]) * 0.5
        path.quadTo(pts[i][0], pts[i][1], mx, my)
    path.lineTo(pts[-1][0], pts[-1][1])
    return path


class _DrawCanvasWindow(QWidget):
    """Click-through full-screen transparent canvas for annotations & gliding cursor."""

    def __init__(self) -> None:
        super().__init__()
        self.setWindowFlags(
            Qt.WindowType.FramelessWindowHint
            | Qt.WindowType.WindowStaysOnTopHint
            | Qt.WindowType.Tool
            | Qt.WindowType.WindowTransparentForInput
        )
        self.setAttribute(Qt.WidgetAttribute.WA_TranslucentBackground, True)
        self.setAttribute(Qt.WidgetAttribute.WA_TransparentForMouseEvents, True)
        self.setAttribute(Qt.WidgetAttribute.WA_ShowWithoutActivating, True)

        screen = QApplication.primaryScreen()
        if screen:
            self.setGeometry(screen.geometry())

        self._shapes: List[dict] = []
        self._cursor_x = 420.0
        self._cursor_y = 320.0
        self._bubble_text = "Connecting..."

    def showEvent(self, event) -> None:  # type: ignore[override]
        super().showEvent(event)
        import sys
        if sys.platform == "win32":
            try:
                import ctypes
                import ctypes.wintypes
                hwnd = ctypes.wintypes.HWND(int(self.winId()))
                GWL_EXSTYLE = -20
                WS_EX_LAYERED = 0x00080000
                WS_EX_TRANSPARENT = 0x00000020
                WS_EX_TOPMOST = 0x00000008
                WS_EX_TOOLWINDOW = 0x00000080
                WS_EX_NOACTIVATE = 0x08000000
                user32 = ctypes.windll.user32
                get_long = getattr(user32, "GetWindowLongPtrW", user32.GetWindowLongW)
                set_long = getattr(user32, "SetWindowLongPtrW", user32.SetWindowLongW)
                get_long.argtypes = [ctypes.wintypes.HWND, ctypes.c_int]
                get_long.restype = ctypes.c_ssize_t
                set_long.argtypes = [ctypes.wintypes.HWND, ctypes.c_int, ctypes.c_ssize_t]
                set_long.restype = ctypes.c_ssize_t
                user32.SetWindowPos.argtypes = [
                    ctypes.wintypes.HWND, ctypes.wintypes.HWND,
                    ctypes.c_int, ctypes.c_int, ctypes.c_int, ctypes.c_int, ctypes.c_uint,
                ]
                ex = get_long(hwnd, GWL_EXSTYLE)
                ex |= (WS_EX_LAYERED | WS_EX_TRANSPARENT | WS_EX_TOPMOST | WS_EX_TOOLWINDOW | WS_EX_NOACTIVATE)
                set_long(hwnd, GWL_EXSTYLE, ex)
                # SWP_NOMOVE | SWP_NOSIZE | SWP_NOACTIVATE | SWP_FRAMECHANGED
                user32.SetWindowPos(hwnd, ctypes.wintypes.HWND(-1), 0, 0, 0, 0, 0x0002 | 0x0001 | 0x0010 | 0x0020)
            except Exception:
                pass

    def add_shape(self, shape: dict) -> None:
        self._shapes.append(shape)
        if len(self._shapes) > 40:
            self._shapes.pop(0)
        self.update()

    def clear_shapes(self) -> None:
        self._shapes.clear()
        self.update()

    def restyle_shapes(self, color: str) -> None:
        if not color:
            return
        for s in self._shapes:
            s["color"] = color
        self.update()

    def set_cursor_state(self, x: float, y: float, text: Optional[str] = None) -> None:
        self._cursor_x = max(12.0, min(self.width() - 160.0, float(x)))
        self._cursor_y = max(32.0, min(self.height() - 48.0, float(y)))
        if text is not None:
            self._bubble_text = text[:32]
        self.update()

    def set_bubble(self, text: str) -> None:
        self._bubble_text = text[:32]
        self.update()

    def paintEvent(self, _event) -> None:  # type: ignore[override]
        painter = QPainter(self)
        painter.setRenderHint(QPainter.RenderHint.Antialiasing, True)

        # Draw annotation shapes
        for s in self._shapes:
            color = _parse_color(s.get("color"))
            width = float(max(2.0, min(20.0, s.get("width", 5.0))))
            pen = QPen(color, width, Qt.PenStyle.SolidLine, Qt.PenCapStyle.RoundCap, Qt.PenJoinStyle.RoundJoin)
            painter.setPen(pen)
            fill = QColor(color)
            fill.setAlpha(34)

            kind = s.get("kind")
            label = s.get("label") or ""

            if kind == "circle":
                cx, cy, r = s["cx"], s["cy"], s["r"]
                painter.setBrush(fill)
                painter.drawEllipse(QPointF(cx, cy), r, r)
                if label:
                    self._draw_badge(painter, cx - r, cy - r - 30, label, color)
            elif kind == "oval":
                cx, cy, rx, ry = s["cx"], s["cy"], s["rx"], s["ry"]
                painter.setBrush(fill)
                painter.drawEllipse(QPointF(cx, cy), rx, ry)
                if label:
                    self._draw_badge(painter, cx - rx, cy - ry - 30, label, color)
            elif kind == "rect":
                rect = QRectF(s["l"], s["t"], s["r"] - s["l"], s["b"] - s["t"])
                painter.setBrush(fill)
                painter.drawRoundedRect(rect, 12, 12)
                if label:
                    self._draw_badge(painter, rect.left(), rect.top() - 30, label, color)
            elif kind == "arrow":
                x1, y1, x2, y2 = s["x1"], s["y1"], s["x2"], s["y2"]
                painter.drawLine(QPointF(x1, y1), QPointF(x2, y2))
                ang = math.atan2(y2 - y1, x2 - x1)
                hlen = max(18.0, width * 3.8)
                wing = math.radians(28.0)
                head = QPolygonF([
                    QPointF(x2, y2),
                    QPointF(x2 - hlen * math.cos(ang - wing), y2 - hlen * math.sin(ang - wing)),
                    QPointF(x2 - hlen * math.cos(ang + wing), y2 - hlen * math.sin(ang + wing)),
                ])
                painter.setBrush(color)
                painter.drawPolygon(head)
                if label:
                    self._draw_badge(painter, (x1 + x2) / 2, (y1 + y2) / 2 - 30, label, color)
            elif kind == "multistroke":
                painter.setBrush(Qt.BrushStyle.NoBrush)
                for stroke in s["strokes"]:
                    if len(stroke) >= 2:
                        painter.drawPath(_build_smooth_path(stroke))
                if label:
                    self._draw_badge(painter, s["bx"], s["by"], label, color)
            elif kind == "text" and label:
                self._draw_badge(painter, s["x"], s["y"], label, color)

        # Draw gliding pointer + compact status bubble
        if self._bubble_text:
            px, py = self._cursor_x, self._cursor_y
            tri = QPolygonF([
                QPointF(px, py),
                QPointF(px, py + 20),
                QPointF(px + 15, py + 12),
            ])
            painter.setPen(QPen(QColor(0, 0, 0, 170), 2))
            painter.setBrush(QColor("#FFFFFF"))
            painter.drawPolygon(tri)
            self._draw_badge(painter, px + 20, py - 2, self._bubble_text, QColor("#0088FF"))

        painter.end()

    def _draw_badge(self, painter: QPainter, x: float, y: float, text: str, accent: QColor) -> None:
        font = QFont("Segoe UI", 10, QFont.Weight.DemiBold)
        painter.setFont(font)
        fm = painter.fontMetrics()
        tw = fm.horizontalAdvance(text)
        th = fm.height()
        pad_h, pad_v = 11, 6
        bw = tw + pad_h * 2
        bh = th + pad_v * 2
        bx = max(6.0, min(float(self.width()) - bw - 6.0, float(x)))
        by = max(6.0, min(float(self.height()) - bh - 6.0, float(y)))
        rect = QRectF(bx, by, bw, bh)
        painter.setPen(QPen(accent, 1.5))
        painter.setBrush(QColor(10, 18, 32, 224))
        painter.drawRoundedRect(rect, 11, 11)
        painter.setPen(QColor("#FFFFFF"))
        painter.drawText(rect, Qt.AlignmentFlag.AlignCenter, text)


class _StopPillWindow(QWidget):
    """Clickable top-left red timer pill (● 00:00) for instant stop."""

    stop_clicked = Signal()

    def __init__(self) -> None:
        super().__init__()
        self.setWindowFlags(
            Qt.WindowType.FramelessWindowHint
            | Qt.WindowType.WindowStaysOnTopHint
            | Qt.WindowType.Tool
        )
        self.setAttribute(Qt.WidgetAttribute.WA_TranslucentBackground, True)
        self.setAttribute(Qt.WidgetAttribute.WA_ShowWithoutActivating, True)

        self._label = QLabel("● 00:00", self)
        self._label.setFont(QFont("Segoe UI", 10, QFont.Weight.Bold))
        self._label.setStyleSheet(
            "background-color: #DC2626; color: #FFFFFF; border-radius: 14px; "
            "padding: 6px 14px;"
        )
        self._label.adjustSize()
        self.resize(self._label.size())
        self.move(22, 22)
        self.setCursor(Qt.CursorShape.PointingHandCursor)

        self._seconds = 0
        self._timer = QTimer(self)
        self._timer.timeout.connect(self._tick)

    def start_timer(self) -> None:
        self._seconds = 0
        self._label.setText("● 00:00")
        self._label.adjustSize()
        self.resize(self._label.size())
        self._timer.start(1000)

    def stop_timer(self) -> None:
        self._timer.stop()

    def _tick(self) -> None:
        self._seconds += 1
        m, s = divmod(self._seconds, 60)
        self._label.setText(f"● {m:02d}:{s:02d}")
        self._label.adjustSize()
        self.resize(self._label.size())

    def mousePressEvent(self, _event) -> None:  # type: ignore[override]
        self.stop_clicked.emit()


class GliderDesktopOverlay:
    def __init__(self, on_stop: callable) -> None:
        self._canvas = _DrawCanvasWindow()
        self._pill = _StopPillWindow()
        self._pill.stop_clicked.connect(on_stop)

    def show(self) -> None:
        self._canvas.clear_shapes()
        self._canvas.set_bubble("Connecting...")
        self._canvas.show()
        self._pill.start_timer()
        self._pill.show()

    def hide(self) -> None:
        self._pill.stop_timer()
        self._pill.hide()
        self._canvas.clear_shapes()
        self._canvas.hide()

    def set_bubble(self, text: str) -> None:
        self._canvas.set_bubble(text)

    def move_cursor(self, x: float, y: float, label: Optional[str] = None) -> None:
        self._canvas.set_cursor_state(x, y, label)

    def add_shape(self, shape: dict) -> None:
        self._canvas.add_shape(shape)

    def clear_shapes(self) -> None:
        self._canvas.clear_shapes()

    def restyle_shapes(self, color: str) -> None:
        self._canvas.restyle_shapes(color)
