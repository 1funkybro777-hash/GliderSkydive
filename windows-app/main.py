"""
Glider Desktop — native Windows companion to Glider Android.

PySide6 Neo-Brutalist 5-slot launcher (HOME · CTRL · MODEL · LOG · KEY) matching
Glider Android's warm cream paper / dark brutalist aesthetic, hard ink shadows,
hazard-gold alert strip, and geometric paper-glider emblem. Starts the background
Gemini Live agent with a minimal click-through overlay, DPAPI-encrypted API key
storage, multi-model fallback, and zero media retention.
"""

from __future__ import annotations

import os
import sys
from pathlib import Path
from typing import Optional

from PySide6.QtCore import Qt, QSize, Signal
from PySide6.QtGui import QAction, QColor, QFont, QIcon, QPainter, QPainterPath, QPixmap
from PySide6.QtWidgets import (
    QApplication,
    QButtonGroup,
    QCheckBox,
    QComboBox,
    QDialog,
    QFrame,
    QGraphicsDropShadowEffect,
    QHBoxLayout,
    QLabel,
    QLineEdit,
    QListWidget,
    QListWidgetItem,
    QMainWindow,
    QMenu,
    QMessageBox,
    QPlainTextEdit,
    QPushButton,
    QScrollArea,
    QStackedWidget,
    QSystemTrayIcon,
    QTextEdit,
    QVBoxLayout,
    QWidget,
)

from desktop_actions import DesktopActions, enable_dpi_awareness, is_admin
from key_store import (
    clear_custom_api_key,
    get_custom_api_key,
    get_default_api_key,
    load_settings,
    masked_preview,
    resolve_api_key,
    save_custom_api_key,
    save_settings,
)
from app_memory import APP_MEMORY
from live_agent import LOG_PATH, GliderLiveAgent, write_log
from model_manager import MODEL_MANAGER
from overlay import GliderDesktopOverlay


def _resource_path(relative: str) -> Path:
    """Resolves bundled asset paths both in dev mode and inside PyInstaller EXE."""
    base = getattr(sys, "_MEIPASS", None)
    if base:
        return Path(base) / relative
    return Path(__file__).resolve().parent / relative


def _palette(dark: bool) -> dict[str, str]:
    if dark:
        return {
            "bg": "#161513",
            "band": "#211F1B",
            "surface": "#262420",
            "input": "#1A1916",
            "ink": "#F4EFE6",
            "muted": "#B5AD9E",
            "border": "#F4EFE6",
            "shadow": "#000000",
            "red": "#DC3538",
            "red_hover": "#B82629",
            "gold": "#F5B400",
            "green": "#34D399",
            "green_bg": "#143326",
            "red_soft": "#3B1A1B",
            "term_bg": "#0F0E0D",
            "term_fg": "#EFE8DA",
        }
    return {
        "bg": "#F4EFE6",
        "band": "#E7DFCC",
        "surface": "#FAF7F1",
        "input": "#FFFFFF",
        "ink": "#141414",
        "muted": "#544E45",
        "border": "#111111",
        "shadow": "#111111",
        "red": "#C8282B",
        "red_hover": "#A51E20",
        "gold": "#F5B400",
        "green": "#0F7A4D",
        "green_bg": "#DFF4E9",
        "red_soft": "#FCE6E6",
        "term_bg": "#171614",
        "term_fg": "#F4EFE6",
    }


def _build_qss(dark: bool) -> str:
    p = _palette(dark)
    return f"""
QMainWindow, QWidget#rootWidget {{
    background-color: {p['bg']};
    color: {p['ink']};
    font-family: "Segoe UI", "Arial", sans-serif;
}}
QScrollArea {{
    border: none;
    background: transparent;
}}
QWidget#scrollBody {{
    background-color: {p['bg']};
}}
QFrame#headerBar {{
    background-color: {p['surface']};
    border-bottom: 3px solid {p['border']};
}}
QFrame#navBar {{
    background-color: {p['surface']};
    border-top: 3px solid {p['border']};
}}
QFrame#card {{
    background-color: {p['surface']};
    border: 2px solid {p['border']};
    border-radius: 2px;
}}
QFrame#sandBand {{
    background-color: {p['band']};
    border-top: 2px solid {p['border']};
    border-bottom: 2px solid {p['border']};
}}
QFrame#sandCard {{
    background-color: {p['band']};
    border: 2px solid {p['border']};
    border-radius: 2px;
}}
QFrame#hazardBanner {{
    background-color: {p['gold']};
    border-bottom: 3px solid #111111;
}}
QLabel#brandTitle {{
    color: {p['ink']};
    font-size: 20px;
    font-weight: 900;
    letter-spacing: 1px;
}}
QLabel#heroTitle {{
    color: {p['ink']};
    font-size: 24px;
    font-weight: 900;
}}
QLabel#slotTitle {{
    color: {p['ink']};
    font-size: 20px;
    font-weight: 900;
}}
QLabel#ribbonTag {{
    background-color: {p['red']};
    color: #FFFFFF;
    border: 2px solid {p['border']};
    border-radius: 1px;
    padding: 3px 10px;
    font-size: 10px;
    font-weight: 900;
    letter-spacing: 1.5px;
}}
QLabel#sectionTitle {{
    color: {p['ink']};
    font-size: 12px;
    font-weight: 900;
    letter-spacing: 1px;
}}
QLabel#muted {{
    color: {p['muted']};
    font-size: 11px;
}}
QLabel#fieldLabel {{
    color: {p['ink']};
    font-size: 11px;
    font-weight: 800;
    letter-spacing: 0.6px;
}}
QLabel#privacyNote {{
    color: {p['green']};
    background-color: {p['green_bg']};
    border: 2px solid {p['border']};
    border-radius: 2px;
    padding: 8px 10px;
    font-size: 11px;
    font-weight: 800;
}}
QLabel#errorBannerText {{
    color: #111111;
    font-size: 11px;
    font-weight: 800;
    border: none;
    background: transparent;
}}
QPushButton#primaryStart {{
    background-color: {p['red']};
    color: #FFFFFF;
    border: 3px solid {p['border']};
    border-radius: 2px;
    font-size: 15px;
    font-weight: 900;
    letter-spacing: 1px;
    padding: 13px 20px;
}}
QPushButton#primaryStart:hover {{
    background-color: {p['red_hover']};
}}
QPushButton#primaryStop {{
    background-color: #111111;
    color: #FFFFFF;
    border: 3px solid {p['red']};
    border-radius: 2px;
    font-size: 15px;
    font-weight: 900;
    letter-spacing: 1px;
    padding: 13px 20px;
}}
QPushButton#primaryStop:hover {{
    background-color: #2A1212;
}}
QPushButton#actionBtn {{
    background-color: {p['red']};
    color: #FFFFFF;
    border: 2px solid {p['border']};
    border-radius: 2px;
    padding: 8px 14px;
    font-size: 11px;
    font-weight: 900;
    letter-spacing: 0.6px;
}}
QPushButton#actionBtn:hover {{
    background-color: {p['red_hover']};
}}
QPushButton#ghostBtn {{
    background-color: {p['input']};
    color: {p['ink']};
    border: 2px solid {p['border']};
    border-radius: 2px;
    padding: 8px 12px;
    font-size: 11px;
    font-weight: 800;
}}
QPushButton#ghostBtn:hover {{
    background-color: {p['band']};
}}
QPushButton#headerIconBtn {{
    background-color: {p['input']};
    color: {p['ink']};
    border: 2px solid {p['border']};
    border-radius: 2px;
    font-size: 14px;
    font-weight: 900;
    min-width: 34px;
    min-height: 34px;
    max-width: 34px;
    max-height: 34px;
}}
QPushButton#headerIconBtn:hover {{
    background-color: {p['band']};
}}
QPushButton#segBtn {{
    background-color: {p['input']};
    color: {p['ink']};
    border: 2px solid {p['border']};
    border-radius: 2px;
    padding: 8px 10px;
    font-size: 11px;
    font-weight: 800;
}}
QPushButton#segBtn:checked {{
    background-color: {p['red']};
    color: #FFFFFF;
}}
QPushButton#tabBtn {{
    background-color: {p['bg']};
    color: {p['ink']};
    border: 2px solid {p['border']};
    border-radius: 2px;
    padding: 9px 4px;
    font-size: 11px;
    font-weight: 900;
    letter-spacing: 0.8px;
}}
QPushButton#tabBtn:checked {{
    background-color: {p['red']};
    color: #FFFFFF;
}}
QPushButton#tileCard {{
    background-color: {p['input']};
    color: {p['ink']};
    border: 2px solid {p['border']};
    border-radius: 2px;
    padding: 12px 10px;
    font-size: 11px;
    font-weight: 900;
}}
QPushButton#tileCard:hover {{
    background-color: {p['surface']};
}}
QLineEdit, QTextEdit, QComboBox {{
    background-color: {p['input']};
    color: {p['ink']};
    border: 2px solid {p['border']};
    border-radius: 2px;
    padding: 7px 9px;
    font-size: 12px;
    font-weight: 600;
}}
QComboBox::drop-down {{
    border-left: 2px solid {p['border']};
    width: 22px;
}}
QLineEdit:focus, QTextEdit:focus {{
    border: 2px solid {p['red']};
}}
QListWidget {{
    background-color: {p['input']};
    color: {p['ink']};
    border: 2px solid {p['border']};
    border-radius: 2px;
    padding: 4px;
    font-size: 11px;
}}
QListWidget::item {{
    padding: 4px 6px;
}}
QListWidget::item:selected {{
    background-color: {p['red']};
    color: #FFFFFF;
}}
QPlainTextEdit#logTerminal {{
    background-color: {p['term_bg']};
    color: {p['term_fg']};
    border: 2px solid {p['border']};
    border-radius: 2px;
    padding: 6px;
    font-family: Consolas, monospace;
    font-size: 10px;
}}
QCheckBox {{
    color: {p['ink']};
    font-size: 12px;
    font-weight: 700;
    spacing: 10px;
}}
QCheckBox::indicator {{
    width: 17px;
    height: 17px;
    border-radius: 1px;
    border: 2px solid {p['border']};
    background: {p['input']};
}}
QCheckBox::indicator:checked {{
    background: {p['red']};
    border-color: {p['border']};
}}
QLabel#footer {{
    color: {p['muted']};
    font-size: 10px;
    font-weight: 800;
    letter-spacing: 0.5px;
}}
"""


def _apply_hard_shadow(widget: QWidget, color_hex: str = "#111111", offset: int = 3) -> None:
    fx = QGraphicsDropShadowEffect(widget)
    fx.setBlurRadius(0)
    fx.setOffset(offset, offset)
    fx.setColor(QColor(color_hex))
    widget.setGraphicsEffect(fx)


def _framed_logo_pixmap(path: Path, size: int = 38) -> QPixmap:
    out = QPixmap(size, size)
    out.fill(QColor("#F4EFE6"))
    painter = QPainter(out)
    painter.setRenderHint(QPainter.RenderHint.Antialiasing, True)
    if path.exists():
        src = QPixmap(str(path))
        if not src.isNull():
            pad = 4
            scaled = src.scaled(
                QSize(size - pad * 2, size - pad * 2),
                Qt.AspectRatioMode.KeepAspectRatio,
                Qt.TransformationMode.SmoothTransformation,
            )
            x = (size - scaled.width()) // 2
            y = (size - scaled.height()) // 2
            painter.drawPixmap(x, y, scaled)
    painter.setPen(QColor("#111111"))
    painter.drawRect(0, 0, size - 1, size - 1)
    painter.drawRect(1, 1, size - 3, size - 3)
    painter.end()
    return out


class GliderMainWindow(QMainWindow):
    _model_refresh_requested = Signal()
    _model_check_done = Signal(bool, str)

    SLOT_KEYS = ("home", "control", "models", "history", "keys")

    def __init__(self) -> None:
        super().__init__()
        self.setWindowTitle("Glider Desktop")
        self.setMinimumSize(460, 660)
        self.resize(500, 760)

        icon_path = _resource_path("assets/glider.ico")
        if icon_path.exists():
            self.setWindowIcon(QIcon(str(icon_path)))

        self._settings = load_settings()
        self._dark_mode = bool(self._settings.get("dark_theme", False))
        self._current_slot = str(self._settings.get("active_slot", "home"))
        if self._current_slot not in self.SLOT_KEYS:
            self._current_slot = "home"

        MODEL_MANAGER.load_from_settings(self._settings)
        self._agent: Optional[GliderLiveAgent] = None
        self._last_actions: Optional[DesktopActions] = None
        self._history_entries: list[dict] = []
        self._pending_entry_id: Optional[int] = None
        self._building_model_ui = False
        self._overlay = GliderDesktopOverlay(on_stop=self._stop_session)
        self._quitting = False
        self._tray: Optional[QSystemTrayIcon] = None
        self._shadow_widgets: list[tuple[QWidget, int]] = []

        self._model_refresh_requested.connect(self._refresh_model_ui)
        self._model_check_done.connect(self._on_model_check_done)
        MODEL_MANAGER.add_listener(self._on_model_manager_changed)

        self._build_ui()
        self._apply_theme()
        self._setup_tray()
        self._refresh_key_status()
        self._refresh_model_ui()
        self._set_running_ui(False)
        self._switch_slot(self._current_slot)

    def _track_shadow(self, widget: QWidget, offset: int = 3) -> None:
        self._shadow_widgets.append((widget, offset))

    def _apply_theme(self) -> None:
        p = _palette(self._dark_mode)
        self.setStyleSheet(_build_qss(self._dark_mode))
        self._theme_btn.setText("☀" if self._dark_mode else "☾")
        for w, off in self._shadow_widgets:
            _apply_hard_shadow(w, p["shadow"], off)
        self._refresh_key_status()
        self._update_history_ui(self._history_entries)
        self._set_running_ui(bool(self._agent and self._agent.is_running))

    def _toggle_theme(self) -> None:
        self._dark_mode = not self._dark_mode
        self._settings["dark_theme"] = self._dark_mode
        save_settings(self._settings)
        self._apply_theme()

    def _wrap_scroll(self, content: QWidget) -> QScrollArea:
        sc = QScrollArea()
        sc.setWidgetResizable(True)
        content.setObjectName("scrollBody")
        sc.setWidget(content)
        return sc

    def _slot_header(self, tag: str, title: str, subtitle: str) -> QVBoxLayout:
        col = QVBoxLayout()
        col.setSpacing(4)
        rib = QLabel(tag)
        rib.setObjectName("ribbonTag")
        rib.setFixedHeight(22)
        rib.setSizePolicy(rib.sizePolicy().horizontalPolicy(), rib.sizePolicy().verticalPolicy())
        rib_row = QHBoxLayout()
        rib_row.addWidget(rib)
        rib_row.addStretch(1)
        col.addLayout(rib_row)
        t = QLabel(title)
        t.setObjectName("slotTitle")
        col.addWidget(t)
        s = QLabel(subtitle)
        s.setObjectName("muted")
        s.setWordWrap(True)
        col.addWidget(s)
        return col

    def _build_ui(self) -> None:
        root = QWidget()
        root.setObjectName("rootWidget")
        root_layout = QVBoxLayout(root)
        root_layout.setContentsMargins(0, 0, 0, 0)
        root_layout.setSpacing(0)

        # ── 1. Hazard Alert / Error Banner ───────────────────────────────────
        self._error_frame = QFrame()
        self._error_frame.setObjectName("hazardBanner")
        ef_l = QHBoxLayout(self._error_frame)
        ef_l.setContentsMargins(12, 7, 10, 7)
        ef_l.setSpacing(8)
        self._error_banner = QLabel("")
        self._error_banner.setObjectName("errorBannerText")
        self._error_banner.setWordWrap(True)
        dismiss_btn = QPushButton("×")
        dismiss_btn.setFixedSize(26, 24)
        dismiss_btn.setStyleSheet(
            "background:#FAF7F1; color:#111111; border:2px solid #111111; font-weight:900; padding:0;"
        )
        dismiss_btn.clicked.connect(self._clear_error)
        ef_l.addWidget(self._error_banner, 1)
        ef_l.addWidget(dismiss_btn)
        self._error_frame.setVisible(False)
        root_layout.addWidget(self._error_frame)

        # ── 2. Sticky Top Header Bar ─────────────────────────────────────────
        header = QFrame()
        header.setObjectName("headerBar")
        hl = QHBoxLayout(header)
        hl.setContentsMargins(14, 10, 14, 10)
        hl.setSpacing(10)

        logo_lbl = QLabel()
        logo_lbl.setFixedSize(38, 38)
        logo_lbl.setPixmap(_framed_logo_pixmap(_resource_path("assets/glider_mark.png"), 38))
        self._track_shadow(logo_lbl, 2)
        hl.addWidget(logo_lbl)

        title_col = QVBoxLayout()
        title_col.setSpacing(0)
        brand = QLabel("GLIDER")
        brand.setObjectName("brandTitle")
        self._status_pill = QLabel("● READY")
        self._status_pill.setFont(QFont("Segoe UI", 8, QFont.Weight.Bold))
        title_col.addWidget(brand)
        title_col.addWidget(self._status_pill)
        hl.addLayout(title_col, 1)

        log_jump_btn = QPushButton("≡")
        log_jump_btn.setObjectName("headerIconBtn")
        log_jump_btn.setToolTip("Open Task History & Diagnostics")
        log_jump_btn.setCursor(Qt.CursorShape.PointingHandCursor)
        log_jump_btn.clicked.connect(lambda: self._switch_slot("history"))
        self._track_shadow(log_jump_btn, 2)
        hl.addWidget(log_jump_btn)

        self._theme_btn = QPushButton("☾")
        self._theme_btn.setObjectName("headerIconBtn")
        self._theme_btn.setToolTip("Toggle Paper / Dark theme")
        self._theme_btn.setCursor(Qt.CursorShape.PointingHandCursor)
        self._theme_btn.clicked.connect(self._toggle_theme)
        self._track_shadow(self._theme_btn, 2)
        hl.addWidget(self._theme_btn)

        root_layout.addWidget(header)

        # ── 3. Stacked Feature Slots ─────────────────────────────────────────
        self._stack = QStackedWidget()
        self._slot_widgets: dict[str, QWidget] = {
            "home": self._wrap_scroll(self._build_home_slot()),
            "control": self._wrap_scroll(self._build_control_slot()),
            "models": self._wrap_scroll(self._build_models_slot()),
            "history": self._wrap_scroll(self._build_history_slot()),
            "keys": self._wrap_scroll(self._build_keys_slot()),
        }
        for key in self.SLOT_KEYS:
            self._stack.addWidget(self._slot_widgets[key])
        root_layout.addWidget(self._stack, 1)

        # ── 4. Bottom Slot Navigation Bar ────────────────────────────────────
        nav = QFrame()
        nav.setObjectName("navBar")
        nav_l = QHBoxLayout(nav)
        nav_l.setContentsMargins(10, 8, 10, 10)
        nav_l.setSpacing(6)
        self._tab_group = QButtonGroup(self)
        self._tab_group.setExclusive(True)
        self._tab_buttons: dict[str, QPushButton] = {}
        for key, label in (
            ("home", "HOME"),
            ("control", "CTRL"),
            ("models", "MODEL"),
            ("history", "LOG"),
            ("keys", "KEY"),
        ):
            btn = QPushButton(label)
            btn.setObjectName("tabBtn")
            btn.setCheckable(True)
            btn.setCursor(Qt.CursorShape.PointingHandCursor)
            btn.clicked.connect(lambda _c, k=key: self._switch_slot(k))
            self._tab_group.addButton(btn)
            self._tab_buttons[key] = btn
            self._track_shadow(btn, 2)
            nav_l.addWidget(btn)
        root_layout.addWidget(nav)

        self.setCentralWidget(root)

    def _build_home_slot(self) -> QWidget:
        page = QWidget()
        pl = QVBoxLayout(page)
        pl.setContentsMargins(0, 0, 0, 0)
        pl.setSpacing(0)

        hero_wrap = QWidget()
        hl = QVBoxLayout(hero_wrap)
        hl.setContentsMargins(18, 24, 18, 22)
        hl.setSpacing(12)

        rib = QLabel("DESKTOP · LIVE AGENT")
        rib.setObjectName("ribbonTag")
        rib_row = QHBoxLayout()
        rib_row.addStretch(1)
        rib_row.addWidget(rib)
        rib_row.addStretch(1)
        hl.addLayout(rib_row)

        hero_title = QLabel("SPEAK ONCE.\nGLIDER FINISHES IT.")
        hero_title.setObjectName("heroTitle")
        hero_title.setAlignment(Qt.AlignmentFlag.AlignCenter)
        hl.addWidget(hero_title)

        hero_sub = QLabel(
            "Real-time voice, adaptive native-res vision, Win32 automation, smooth vector drawing & automatic model fallback."
        )
        hero_sub.setObjectName("muted")
        hero_sub.setAlignment(Qt.AlignmentFlag.AlignCenter)
        hero_sub.setWordWrap(True)
        hl.addWidget(hero_sub)

        self._hero_model_pill = QPushButton("ACTIVE: GEMINI 4 LIVE  ·  VISION: HELIUM  ▾")
        self._hero_model_pill.setObjectName("ghostBtn")
        self._hero_model_pill.setCursor(Qt.CursorShape.PointingHandCursor)
        self._hero_model_pill.clicked.connect(lambda: self._switch_slot("models"))
        self._track_shadow(self._hero_model_pill, 2)
        hl.addWidget(self._hero_model_pill, 0, Qt.AlignmentFlag.AlignCenter)

        self._toggle_btn = QPushButton("▶  START GLIDER")
        self._toggle_btn.setObjectName("primaryStart")
        self._toggle_btn.setCursor(Qt.CursorShape.PointingHandCursor)
        self._toggle_btn.clicked.connect(self._on_toggle_clicked)
        self._track_shadow(self._toggle_btn, 4)
        hl.addWidget(self._toggle_btn)

        sec_btn = QPushButton("⚙  MANAGE MODELS")
        sec_btn.setObjectName("ghostBtn")
        sec_btn.setCursor(Qt.CursorShape.PointingHandCursor)
        sec_btn.clicked.connect(lambda: self._switch_slot("models"))
        self._track_shadow(sec_btn, 3)
        hl.addWidget(sec_btn)

        # Active-only live command box
        self._cmd_card = QFrame()
        self._cmd_card.setObjectName("card")
        cmd_l = QVBoxLayout(self._cmd_card)
        cmd_l.setContentsMargins(12, 10, 12, 12)
        cmd_l.setSpacing(8)
        cmd_title = QLabel("SEND LIVE COMMAND")
        cmd_title.setObjectName("sectionTitle")
        cmd_l.addWidget(cmd_title)

        cmd_row = QHBoxLayout()
        cmd_row.setSpacing(6)
        self._cmd_input = QLineEdit()
        self._cmd_input.setPlaceholderText("e.g. YouTube par funny video chala do")
        self._cmd_input.returnPressed.connect(self._send_live_command)
        send_btn = QPushButton("SEND")
        send_btn.setObjectName("actionBtn")
        send_btn.setCursor(Qt.CursorShape.PointingHandCursor)
        send_btn.clicked.connect(self._send_live_command)
        self._mute_btn = QPushButton("Mute Mic")
        self._mute_btn.setObjectName("ghostBtn")
        self._mute_btn.setCheckable(True)
        self._mute_btn.setCursor(Qt.CursorShape.PointingHandCursor)
        self._mute_btn.clicked.connect(self._toggle_mic_mute)
        cmd_row.addWidget(self._cmd_input, 1)
        cmd_row.addWidget(send_btn)
        cmd_row.addWidget(self._mute_btn)
        cmd_l.addLayout(cmd_row)
        self._cmd_card.setVisible(False)
        self._track_shadow(self._cmd_card, 3)
        hl.addWidget(self._cmd_card)

        stars = QLabel("★  Gemini Live WS  ·  Helium & Hydrogen REST  ·  RAM-Only")
        stars.setObjectName("muted")
        stars.setAlignment(Qt.AlignmentFlag.AlignCenter)
        hl.addWidget(stars)
        pl.addWidget(hero_wrap)

        # Parchment sand band (echoing AVAILABLE ON 2x2 grid in reference)
        band = QFrame()
        band.setObjectName("sandBand")
        bl = QVBoxLayout(band)
        bl.setContentsMargins(16, 18, 16, 20)
        bl.setSpacing(10)

        b_title = QLabel("SYSTEM STATUS & SLOTS")
        b_title.setObjectName("sectionTitle")
        b_title.setAlignment(Qt.AlignmentFlag.AlignCenter)
        bl.addWidget(b_title)

        admin_txt = "● ADMIN" if is_admin() else "○ STANDARD"
        r1 = QHBoxLayout()
        r1.setSpacing(8)
        t_adm = QPushButton(admin_txt)
        t_adm.setObjectName("tileCard")
        t_adm.clicked.connect(lambda: self._switch_slot("history"))
        self._track_shadow(t_adm, 2)
        self._home_key_tile = QPushButton("○ API KEY")
        self._home_key_tile.setObjectName("tileCard")
        self._home_key_tile.setCursor(Qt.CursorShape.PointingHandCursor)
        self._home_key_tile.clicked.connect(lambda: self._switch_slot("keys"))
        self._track_shadow(self._home_key_tile, 2)
        r1.addWidget(t_adm)
        r1.addWidget(self._home_key_tile)
        bl.addLayout(r1)

        r2 = QHBoxLayout()
        r2.setSpacing(8)
        t_ctrl = QPushButton("CTRL  →\nSpeed & Vision")
        t_ctrl.setObjectName("tileCard")
        t_ctrl.setCursor(Qt.CursorShape.PointingHandCursor)
        t_ctrl.clicked.connect(lambda: self._switch_slot("control"))
        self._track_shadow(t_ctrl, 2)
        t_mod = QPushButton("MODEL  →\nFallback Chain")
        t_mod.setObjectName("tileCard")
        t_mod.setCursor(Qt.CursorShape.PointingHandCursor)
        t_mod.clicked.connect(lambda: self._switch_slot("models"))
        self._track_shadow(t_mod, 2)
        t_log = QPushButton("LOG  →\nUndo & Tests")
        t_log.setObjectName("tileCard")
        t_log.setCursor(Qt.CursorShape.PointingHandCursor)
        t_log.clicked.connect(lambda: self._switch_slot("history"))
        self._track_shadow(t_log, 2)
        r2.addWidget(t_ctrl)
        r2.addWidget(t_mod)
        r2.addWidget(t_log)
        bl.addLayout(r2)

        pl.addWidget(band)
        pl.addStretch(1)
        return page

    def _build_control_slot(self) -> QWidget:
        page = QWidget()
        layout = QVBoxLayout(page)
        layout.setContentsMargins(16, 16, 16, 20)
        layout.setSpacing(12)
        layout.addLayout(self._slot_header("CONTROL SLOT", "AGENT CONTROLS", "Tune voice, native-res screen vision, speed, safety & prompts."))

        pref_card = QFrame()
        pref_card.setObjectName("card")
        pref_l = QVBoxLayout(pref_card)
        pref_l.setContentsMargins(14, 12, 14, 14)
        pref_l.setSpacing(9)

        self._chk_speak = QCheckBox("Speak replies (24 kHz voice output)")
        self._chk_speak.setChecked(bool(self._settings.get("speak_replies", True)))
        self._chk_speak.toggled.connect(self._persist_settings)
        pref_l.addWidget(self._chk_speak)

        self._chk_screen = QCheckBox("Live screen vision (adaptive up to native res)")
        self._chk_screen.setChecked(bool(self._settings.get("share_screen", True)))
        self._chk_screen.toggled.connect(self._persist_settings)
        pref_l.addWidget(self._chk_screen)

        self._chk_teach = QCheckBox("Teaching Mode (OFF = full mouse & app control)")
        self._chk_teach.setChecked(bool(self._settings.get("teaching_mode", False)))
        self._chk_teach.toggled.connect(self._persist_settings)
        pref_l.addWidget(self._chk_teach)

        self._chk_confirm = QCheckBox("Confirm destructive actions (move, settings, risky)")
        self._chk_confirm.setChecked(bool(self._settings.get("confirm_sensitive", True)))
        self._chk_confirm.toggled.connect(self._persist_settings)
        pref_l.addWidget(self._chk_confirm)

        self._chk_think = QCheckBox("Thinking Mode (Beta — keep OFF for reliable tools)")
        self._chk_think.setChecked(bool(self._settings.get("thinking_mode", False)))
        self._chk_think.toggled.connect(self._persist_settings)
        pref_l.addWidget(self._chk_think)
        self._track_shadow(pref_card, 3)
        layout.addWidget(pref_card)

        # Resolution & Speed card
        tune_card = QFrame()
        tune_card.setObjectName("card")
        tl = QVBoxLayout(tune_card)
        tl.setContentsMargins(14, 12, 14, 14)
        tl.setSpacing(8)

        res_lbl = QLabel("SCREEN RESOLUTION")
        res_lbl.setObjectName("fieldLabel")
        tl.addWidget(res_lbl)
        res_row = QHBoxLayout()
        res_row.setSpacing(6)
        self._stream_group = QButtonGroup(self)
        self._stream_group.setExclusive(True)
        current_stream = str(self._settings.get("stream_mode", "auto")).lower()
        self._stream_buttons: dict[str, QPushButton] = {}
        for key, label in (("auto", "AUTO MAX"), ("native", "NATIVE"), ("1280", "1280p"), ("960", "960p")):
            btn = QPushButton(label)
            btn.setObjectName("segBtn")
            btn.setCheckable(True)
            btn.setCursor(Qt.CursorShape.PointingHandCursor)
            btn.setChecked(key == current_stream)
            btn.clicked.connect(lambda _c, k=key: self._set_stream_mode(k))
            self._stream_group.addButton(btn)
            self._stream_buttons[key] = btn
            res_row.addWidget(btn)
        if not any(b.isChecked() for b in self._stream_buttons.values()):
            self._stream_buttons["auto"].setChecked(True)
        tl.addLayout(res_row)

        speed_lbl = QLabel("CURSOR & ACTION SPEED")
        speed_lbl.setObjectName("fieldLabel")
        tl.addWidget(speed_lbl)
        speed_row = QHBoxLayout()
        speed_row.setSpacing(6)
        self._speed_group = QButtonGroup(self)
        self._speed_group.setExclusive(True)
        current_speed = str(self._settings.get("speed_mode", "balanced")).lower()
        self._speed_buttons: dict[str, QPushButton] = {}
        for key, label in (("deliberate", "DELIBERATE"), ("balanced", "BALANCED"), ("fast", "FAST")):
            btn = QPushButton(label)
            btn.setObjectName("segBtn")
            btn.setCheckable(True)
            btn.setCursor(Qt.CursorShape.PointingHandCursor)
            btn.setChecked(key == current_speed)
            btn.clicked.connect(lambda _c, k=key: self._set_speed(k))
            self._speed_group.addButton(btn)
            self._speed_buttons[key] = btn
            speed_row.addWidget(btn)
        if not any(b.isChecked() for b in self._speed_buttons.values()):
            self._speed_buttons["balanced"].setChecked(True)
        tl.addLayout(speed_row)
        self._track_shadow(tune_card, 3)
        layout.addWidget(tune_card)

        # Custom instructions card
        ci_card = QFrame()
        ci_card.setObjectName("card")
        cil = QVBoxLayout(ci_card)
        cil.setContentsMargins(14, 12, 14, 14)
        cil.setSpacing(8)
        ci_lbl = QLabel("CUSTOM INSTRUCTIONS")
        ci_lbl.setObjectName("fieldLabel")
        cil.addWidget(ci_lbl)
        self._ci_edit = QTextEdit()
        self._ci_edit.setPlaceholderText("e.g. Reply in Hindi, prefer Chrome for web links...")
        self._ci_edit.setFixedHeight(74)
        self._ci_edit.setPlainText(str(self._settings.get("custom_instructions", "")))
        cil.addWidget(self._ci_edit)
        ci_row = QHBoxLayout()
        ci_row.setSpacing(8)
        save_ci_btn = QPushButton("SAVE INSTRUCTIONS")
        save_ci_btn.setObjectName("actionBtn")
        save_ci_btn.setCursor(Qt.CursorShape.PointingHandCursor)
        save_ci_btn.clicked.connect(self._save_custom_instructions)
        self._track_shadow(save_ci_btn, 2)
        app_cards_btn = QPushButton("APP CARDS & RULES")
        app_cards_btn.setObjectName("ghostBtn")
        app_cards_btn.setCursor(Qt.CursorShape.PointingHandCursor)
        app_cards_btn.clicked.connect(self._open_app_cards_dialog)
        self._track_shadow(app_cards_btn, 2)
        ci_row.addWidget(save_ci_btn)
        ci_row.addWidget(app_cards_btn)
        ci_row.addStretch(1)
        cil.addLayout(ci_row)
        self._track_shadow(ci_card, 3)
        layout.addWidget(ci_card)

        privacy = QLabel(
            "● ZERO MEDIA RETENTION — RAM ONLY.  Stop: Ctrl+Shift+X / double Esc.  Mute: Ctrl+Alt+M.  Type: Ctrl+Alt+Space."
        )
        privacy.setObjectName("privacyNote")
        privacy.setWordWrap(True)
        layout.addWidget(privacy)
        layout.addStretch(1)
        return page

    def _build_models_slot(self) -> QWidget:
        page = QWidget()
        layout = QVBoxLayout(page)
        layout.setContentsMargins(16, 16, 16, 20)
        layout.setSpacing(12)
        layout.addLayout(self._slot_header("MODEL SLOT", "MODELS & FALLBACK", "Separate Live WS & REST tracks with automatic quota recovery."))

        top_btns = QHBoxLayout()
        top_btns.setSpacing(8)
        self._model_check_btn = QPushButton("CHECK MODELS")
        self._model_check_btn.setObjectName("ghostBtn")
        self._model_check_btn.setCursor(Qt.CursorShape.PointingHandCursor)
        self._model_check_btn.clicked.connect(self._check_models_availability)
        self._track_shadow(self._model_check_btn, 2)
        top_btns.addWidget(self._model_check_btn)
        top_btns.addStretch(1)
        layout.addLayout(top_btns)

        active_card = QFrame()
        active_card.setObjectName("sandCard")
        al = QVBoxLayout(active_card)
        al.setContentsMargins(14, 12, 14, 12)
        al.setSpacing(4)
        self._active_live_lbl = QLabel("ACTIVE MODEL: Gemini 4 Live")
        self._active_live_lbl.setObjectName("fieldLabel")
        self._active_live_lbl.setWordWrap(True)
        self._active_rest_lbl = QLabel("VISION / SKETCH: Gemini Helium")
        self._active_rest_lbl.setObjectName("muted")
        self._active_rest_lbl.setWordWrap(True)
        al.addWidget(self._active_live_lbl)
        al.addWidget(self._active_rest_lbl)
        self._track_shadow(active_card, 3)
        layout.addWidget(active_card)

        tog_card = QFrame()
        tog_card.setObjectName("card")
        tgl = QVBoxLayout(tog_card)
        tgl.setContentsMargins(14, 10, 14, 10)
        tgl.setSpacing(8)
        self._chk_auto_fallback = QCheckBox("Automatic fallback on quota / 429 / outage")
        self._chk_auto_fallback.setChecked(bool(MODEL_MANAGER.config.auto_fallback))
        self._chk_auto_fallback.toggled.connect(self._on_auto_fallback_toggled)
        self._chk_auto_return = QCheckBox("Auto-return to primary model when idle")
        self._chk_auto_return.setChecked(bool(MODEL_MANAGER.config.auto_return_primary))
        self._chk_auto_return.toggled.connect(self._on_auto_return_toggled)
        tgl.addWidget(self._chk_auto_fallback)
        tgl.addWidget(self._chk_auto_return)
        self._track_shadow(tog_card, 3)
        layout.addWidget(tog_card)

        # Live WS card
        live_card = QFrame()
        live_card.setObjectName("card")
        ll = QVBoxLayout(live_card)
        ll.setContentsMargins(14, 12, 14, 12)
        ll.setSpacing(6)
        l_lbl = QLabel("LIVE VOICE & SCREEN (BIDI WS)")
        l_lbl.setObjectName("fieldLabel")
        ll.addWidget(l_lbl)
        self._live_primary_combo = QComboBox()
        self._live_primary_combo.currentIndexChanged.connect(self._on_live_primary_changed)
        ll.addWidget(self._live_primary_combo)
        l_row = QHBoxLayout()
        l_row.setSpacing(6)
        self._live_fb_list = QListWidget()
        self._live_fb_list.setFixedHeight(78)
        l_btns = QVBoxLayout()
        l_btns.setSpacing(4)
        lu = QPushButton("↑")
        lu.setObjectName("ghostBtn")
        lu.setFixedWidth(36)
        lu.clicked.connect(lambda: self._move_fallback("live", -1))
        ld = QPushButton("↓")
        ld.setObjectName("ghostBtn")
        ld.setFixedWidth(36)
        ld.clicked.connect(lambda: self._move_fallback("live", 1))
        l_btns.addWidget(lu)
        l_btns.addWidget(ld)
        l_row.addWidget(self._live_fb_list, 1)
        l_row.addLayout(l_btns)
        ll.addLayout(l_row)
        self._track_shadow(live_card, 3)
        layout.addWidget(live_card)

        # REST card (Helium & Hydrogen)
        rest_card = QFrame()
        rest_card.setObjectName("card")
        rl = QVBoxLayout(rest_card)
        rl.setContentsMargins(14, 12, 14, 12)
        rl.setSpacing(6)
        r_lbl = QLabel("VISION, VERIFY & SKETCH (REST)")
        r_lbl.setObjectName("fieldLabel")
        rl.addWidget(r_lbl)
        r_note = QLabel("Helium & 4 Hydrogen run here (no Live WS audio).")
        r_note.setObjectName("muted")
        rl.addWidget(r_note)
        self._rest_primary_combo = QComboBox()
        self._rest_primary_combo.currentIndexChanged.connect(self._on_rest_primary_changed)
        rl.addWidget(self._rest_primary_combo)
        r_row = QHBoxLayout()
        r_row.setSpacing(6)
        self._rest_fb_list = QListWidget()
        self._rest_fb_list.setFixedHeight(78)
        r_btns = QVBoxLayout()
        r_btns.setSpacing(4)
        ru = QPushButton("↑")
        ru.setObjectName("ghostBtn")
        ru.setFixedWidth(36)
        ru.clicked.connect(lambda: self._move_fallback("rest", -1))
        rd = QPushButton("↓")
        rd.setObjectName("ghostBtn")
        rd.setFixedWidth(36)
        rd.clicked.connect(lambda: self._move_fallback("rest", 1))
        r_btns.addWidget(ru)
        r_btns.addWidget(rd)
        r_row.addWidget(self._rest_fb_list, 1)
        r_row.addLayout(r_btns)
        rl.addLayout(r_row)
        self._track_shadow(rest_card, 3)
        layout.addWidget(rest_card)

        # Custom model adder
        add_card = QFrame()
        add_card.setObjectName("card")
        adl = QHBoxLayout(add_card)
        adl.setContentsMargins(12, 10, 12, 10)
        adl.setSpacing(6)
        self._custom_model_input = QLineEdit()
        self._custom_model_input.setPlaceholderText("Add custom Gemini model ID...")
        self._custom_model_track = QComboBox()
        self._custom_model_track.addItem("REST", "rest")
        self._custom_model_track.addItem("Live WS", "live")
        add_btn = QPushButton("ADD")
        add_btn.setObjectName("actionBtn")
        add_btn.setCursor(Qt.CursorShape.PointingHandCursor)
        add_btn.clicked.connect(self._add_custom_model)
        adl.addWidget(self._custom_model_input, 1)
        adl.addWidget(self._custom_model_track)
        adl.addWidget(add_btn)
        self._track_shadow(add_card, 3)
        layout.addWidget(add_card)

        # Switch history
        sw_card = QFrame()
        sw_card.setObjectName("card")
        swl = QVBoxLayout(sw_card)
        swl.setContentsMargins(14, 10, 14, 12)
        swl.setSpacing(6)
        sw_lbl = QLabel("SWITCH HISTORY")
        sw_lbl.setObjectName("fieldLabel")
        swl.addWidget(sw_lbl)
        self._switch_history_list = QListWidget()
        self._switch_history_list.setFixedHeight(86)
        self._switch_history_list.addItem("No model switches yet.")
        swl.addWidget(self._switch_history_list)
        self._track_shadow(sw_card, 3)
        layout.addWidget(sw_card)
        layout.addStretch(1)
        return page

    def _build_history_slot(self) -> QWidget:
        page = QWidget()
        layout = QVBoxLayout(page)
        layout.setContentsMargins(16, 16, 16, 20)
        layout.setSpacing(12)
        layout.addLayout(self._slot_header("LOG SLOT", "TASK HISTORY & LAB", "Action log, pending approvals, Undo Last & Win32 self-tests."))

        hist_card = QFrame()
        hist_card.setObjectName("card")
        hl = QVBoxLayout(hist_card)
        hl.setContentsMargins(14, 12, 14, 14)
        hl.setSpacing(8)

        hdr = QHBoxLayout()
        ht = QLabel("RECENT ACTIONS")
        ht.setObjectName("sectionTitle")
        self._history_summary = QLabel("✓ 0  ·  ✗ 0  ·  ⏳ 0")
        self._history_summary.setObjectName("fieldLabel")
        hdr.addWidget(ht)
        hdr.addStretch(1)
        hdr.addWidget(self._history_summary)
        hl.addLayout(hdr)

        self._pending_bar = QFrame()
        self._pending_bar.setObjectName("hazardBanner")
        pend_l = QVBoxLayout(self._pending_bar)
        pend_l.setContentsMargins(10, 8, 10, 8)
        pend_l.setSpacing(6)
        self._pending_label = QLabel("")
        self._pending_label.setObjectName("errorBannerText")
        self._pending_label.setWordWrap(True)
        pend_l.addWidget(self._pending_label)
        pbtns = QHBoxLayout()
        pbtns.setSpacing(8)
        approve_btn = QPushButton("APPROVE")
        approve_btn.setStyleSheet(
            "background:#0F7A4D; color:#FFFFFF; border:2px solid #111111; padding:6px 12px; font-weight:900; font-size:11px;"
        )
        approve_btn.clicked.connect(self._approve_pending_action)
        cancel_btn = QPushButton("CANCEL")
        cancel_btn.setStyleSheet(
            "background:#C8282B; color:#FFFFFF; border:2px solid #111111; padding:6px 12px; font-weight:900; font-size:11px;"
        )
        cancel_btn.clicked.connect(self._dismiss_pending_action)
        pbtns.addWidget(approve_btn)
        pbtns.addWidget(cancel_btn)
        pbtns.addStretch(1)
        pend_l.addLayout(pbtns)
        self._pending_bar.setVisible(False)
        hl.addWidget(self._pending_bar)

        self._history_list = QListWidget()
        self._history_list.setFixedHeight(140)
        self._history_list.addItem("Completed, failed, and pending actions will appear here with timestamps.")
        hl.addWidget(self._history_list)

        hbtns = QHBoxLayout()
        hbtns.setSpacing(6)
        self._undo_btn = QPushButton("UNDO LAST")
        self._undo_btn.setObjectName("actionBtn")
        self._undo_btn.setCursor(Qt.CursorShape.PointingHandCursor)
        self._undo_btn.clicked.connect(self._undo_last_action)
        refresh_btn = QPushButton("REFRESH")
        refresh_btn.setObjectName("ghostBtn")
        refresh_btn.clicked.connect(self._refresh_history_ui)
        clear_btn = QPushButton("CLEAR")
        clear_btn.setObjectName("ghostBtn")
        clear_btn.clicked.connect(self._clear_task_history)
        hbtns.addWidget(self._undo_btn)
        hbtns.addWidget(refresh_btn)
        hbtns.addWidget(clear_btn)
        hbtns.addStretch(1)
        hl.addLayout(hbtns)
        self._track_shadow(hist_card, 3)
        layout.addWidget(hist_card)

        diag_card = QFrame()
        diag_card.setObjectName("card")
        dl = QVBoxLayout(diag_card)
        dl.setContentsMargins(14, 12, 14, 14)
        dl.setSpacing(8)
        dt = QLabel("DIAGNOSTICS & SELF-TEST")
        dt.setObjectName("sectionTitle")
        dl.addWidget(dt)
        admin_txt = "Yes" if is_admin() else "No"
        self._stats_label = QLabel(f"Model: —  |  Frames: 0  |  Actions: 0  |  Admin: {admin_txt}")
        self._stats_label.setObjectName("muted")
        self._stats_label.setWordWrap(True)
        dl.addWidget(self._stats_label)

        test_row = QHBoxLayout()
        test_row.setSpacing(6)
        t_mouse = QPushButton("TEST MOUSE")
        t_mouse.setObjectName("ghostBtn")
        t_mouse.clicked.connect(self._run_mouse_test)
        t_yt = QPushButton("TEST YOUTUBE")
        t_yt.setObjectName("ghostBtn")
        t_yt.clicked.connect(self._run_youtube_test)
        t_log = QPushButton("OPEN LOG")
        t_log.setObjectName("ghostBtn")
        t_log.clicked.connect(self._open_log_file)
        test_row.addWidget(t_mouse)
        test_row.addWidget(t_yt)
        test_row.addWidget(t_log)
        dl.addLayout(test_row)

        self._log_box = QPlainTextEdit()
        self._log_box.setObjectName("logTerminal")
        self._log_box.setReadOnly(True)
        self._log_box.setMaximumBlockCount(150)
        self._log_box.setFixedHeight(112)
        self._log_box.setPlaceholderText("Live tool calls, screen frames, and errors appear here...")
        dl.addWidget(self._log_box)
        self._track_shadow(diag_card, 3)
        layout.addWidget(diag_card)
        layout.addStretch(1)
        return page

    def _build_keys_slot(self) -> QWidget:
        page = QWidget()
        layout = QVBoxLayout(page)
        layout.setContentsMargins(16, 16, 16, 20)
        layout.setSpacing(12)
        layout.addLayout(self._slot_header("KEY VAULT", "GEMINI API KEY", "Encrypted with Windows DPAPI (bound to your Windows user account)."))

        key_card = QFrame()
        key_card.setObjectName("card")
        kl = QVBoxLayout(key_card)
        kl.setContentsMargins(14, 14, 14, 14)
        kl.setSpacing(8)

        kh = QHBoxLayout()
        kt = QLabel("KEY STATUS")
        kt.setObjectName("sectionTitle")
        self._key_badge = QLabel("CHECKING...")
        self._key_badge.setFont(QFont("Segoe UI", 8, QFont.Weight.Bold))
        kh.addWidget(kt)
        kh.addStretch(1)
        kh.addWidget(self._key_badge)
        kl.addLayout(kh)

        self._key_preview = QLabel("")
        self._key_preview.setObjectName("muted")
        kl.addWidget(self._key_preview)

        row = QHBoxLayout()
        row.setSpacing(6)
        self._key_input = QLineEdit()
        self._key_input.setPlaceholderText("Paste AIza... Gemini API key")
        self._key_input.setEchoMode(QLineEdit.EchoMode.Password)
        self._show_key_btn = QPushButton("SHOW")
        self._show_key_btn.setObjectName("ghostBtn")
        self._show_key_btn.setCheckable(True)
        self._show_key_btn.toggled.connect(self._toggle_key_visibility)
        row.addWidget(self._key_input, 1)
        row.addWidget(self._show_key_btn)
        kl.addLayout(row)

        btns = QHBoxLayout()
        btns.setSpacing(8)
        save_btn = QPushButton("SAVE KEY")
        save_btn.setObjectName("actionBtn")
        save_btn.setCursor(Qt.CursorShape.PointingHandCursor)
        save_btn.clicked.connect(self._save_api_key)
        self._track_shadow(save_btn, 2)
        self._clear_key_btn = QPushButton("CLEAR")
        self._clear_key_btn.setObjectName("ghostBtn")
        self._clear_key_btn.setCursor(Qt.CursorShape.PointingHandCursor)
        self._clear_key_btn.clicked.connect(self._clear_api_key)
        btns.addWidget(save_btn)
        btns.addWidget(self._clear_key_btn)
        btns.addStretch(1)
        kl.addLayout(btns)
        self._track_shadow(key_card, 3)
        layout.addWidget(key_card)

        info_card = QFrame()
        info_card.setObjectName("sandCard")
        il = QVBoxLayout(info_card)
        il.setContentsMargins(14, 12, 14, 12)
        il.setSpacing(4)
        it = QLabel("PLUGINS & RUNTIME")
        it.setObjectName("sectionTitle")
        il.addWidget(it)
        try:
            from plugins import active_plugins_summary
            plug_txt = active_plugins_summary()
        except Exception:
            plug_txt = "SmoothDraw · VectorText · System · Files"
        il.addWidget(QLabel(f"Plugins: {plug_txt}"))
        try:
            from updater import APP_VERSION
            ver_txt = f"v{APP_VERSION}"
        except Exception:
            ver_txt = "v1.2.0"
        upd_row = QHBoxLayout()
        upd_row.setSpacing(8)
        self._ver_lbl = QLabel(f"Version: {ver_txt}  ·  Offline Fast-Path ON")
        self._ver_lbl.setObjectName("footer")
        upd_btn = QPushButton("Check for Updates")
        upd_btn.setObjectName("ghostBtn")
        upd_btn.setCursor(Qt.CursorShape.PointingHandCursor)
        upd_btn.clicked.connect(self._on_check_updates)
        upd_row.addWidget(self._ver_lbl, 1)
        upd_row.addWidget(upd_btn)
        il.addLayout(upd_row)
        footer = QLabel("Powered by Gemini Live + Fast Flash-Lite REST")
        footer.setObjectName("footer")
        il.addWidget(footer)
        self._track_shadow(info_card, 3)
        layout.addWidget(info_card)
        layout.addStretch(1)
        return page

    def _switch_slot(self, slot: str) -> None:
        if slot not in self.SLOT_KEYS:
            return
        self._current_slot = slot
        self._stack.setCurrentWidget(self._slot_widgets[slot])
        if slot in self._tab_buttons:
            self._tab_buttons[slot].setChecked(True)
        self._settings["active_slot"] = slot
        save_settings(self._settings)

    def _current_stream_mode(self) -> str:
        for k, btn in self._stream_buttons.items():
            if btn.isChecked():
                return k
        return "auto"

    def _set_stream_mode(self, mode: str) -> None:
        self._settings["stream_mode"] = mode
        save_settings(self._settings)
        if self._agent:
            self._agent.stream_mode = mode
            self._agent._quality.mode = mode

    def _current_speed(self) -> str:
        for k, btn in self._speed_buttons.items():
            if btn.isChecked():
                return k
        return "balanced"

    def _set_speed(self, speed: str) -> None:
        self._settings["speed_mode"] = speed
        save_settings(self._settings)
        if self._agent:
            self._agent.actions.set_speed_mode(speed)

    def _persist_settings(self) -> None:
        self._settings["speak_replies"] = self._chk_speak.isChecked()
        self._settings["share_screen"] = self._chk_screen.isChecked()
        self._settings["teaching_mode"] = self._chk_teach.isChecked()
        self._settings["confirm_sensitive"] = self._chk_confirm.isChecked()
        self._settings["thinking_mode"] = self._chk_think.isChecked()
        self._settings["stream_mode"] = self._current_stream_mode()
        self._settings["speed_mode"] = self._current_speed()
        MODEL_MANAGER.export_to_settings(self._settings)
        save_settings(self._settings)

    def _on_model_manager_changed(self) -> None:
        self._model_refresh_requested.emit()

    def _refresh_model_ui(self) -> None:
        self._building_model_ui = True
        try:
            live_active = MODEL_MANAGER.display_name(MODEL_MANAGER.active_live_model)
            live_reason = MODEL_MANAGER.last_live_reason or "Ready"
            rest_active = MODEL_MANAGER.display_name(MODEL_MANAGER.active_rest_model)
            rest_reason = MODEL_MANAGER.last_rest_reason or "Ready"

            self._hero_model_pill.setText(f"ACTIVE: {live_active.upper()}  ·  REST: {rest_active.upper()}  ▾")
            self._active_live_lbl.setText(f"ACTIVE MODEL: {live_active.upper()}  —  {live_reason}")
            self._active_rest_lbl.setText(f"Vision / Sketch: {rest_active} ({rest_reason})")

            self._chk_auto_fallback.setChecked(bool(MODEL_MANAGER.config.auto_fallback))
            self._chk_auto_return.setChecked(bool(MODEL_MANAGER.config.auto_return_primary))

            self._live_primary_combo.clear()
            for spec in MODEL_MANAGER.all_models("live"):
                st = MODEL_MANAGER.status_label(spec.id)
                self._live_primary_combo.addItem(f"{spec.display_name} ({spec.badge} · {st})", spec.id)
            idx_l = self._live_primary_combo.findData(MODEL_MANAGER.config.live_primary)
            if idx_l >= 0:
                self._live_primary_combo.setCurrentIndex(idx_l)

            self._live_fb_list.clear()
            for idx, mid in enumerate(MODEL_MANAGER.config.live_fallbacks, start=1):
                item = QListWidgetItem(f"#{idx}: {MODEL_MANAGER.display_name(mid)} [{MODEL_MANAGER.status_label(mid)}]")
                item.setData(Qt.ItemDataRole.UserRole, mid)
                self._live_fb_list.addItem(item)

            self._rest_primary_combo.clear()
            for spec in MODEL_MANAGER.all_models("rest"):
                st = MODEL_MANAGER.status_label(spec.id)
                self._rest_primary_combo.addItem(f"{spec.display_name} ({spec.badge} · {st})", spec.id)
            idx_r = self._rest_primary_combo.findData(MODEL_MANAGER.config.rest_primary)
            if idx_r >= 0:
                self._rest_primary_combo.setCurrentIndex(idx_r)

            self._rest_fb_list.clear()
            for idx, mid in enumerate(MODEL_MANAGER.config.rest_fallbacks, start=1):
                item = QListWidgetItem(f"#{idx}: {MODEL_MANAGER.display_name(mid)} [{MODEL_MANAGER.status_label(mid)}]")
                item.setData(Qt.ItemDataRole.UserRole, mid)
                self._rest_fb_list.addItem(item)

            sw_hist = MODEL_MANAGER.get_switch_history()
            self._switch_history_list.clear()
            if not sw_hist:
                self._switch_history_list.addItem("No model switches yet.")
            else:
                for ev in reversed(sw_hist[-15:]):
                    self._switch_history_list.addItem(
                        f"[{ev['t']}] {ev['track'].upper()}: {ev['from']} -> {ev['to']} — {ev['reason']}"
                    )
        finally:
            self._building_model_ui = False

    def _on_auto_fallback_toggled(self, checked: bool) -> None:
        if self._building_model_ui:
            return
        MODEL_MANAGER.set_auto_fallback(checked)
        self._persist_settings()

    def _on_auto_return_toggled(self, checked: bool) -> None:
        if self._building_model_ui:
            return
        MODEL_MANAGER.set_auto_return_primary(checked)
        self._persist_settings()

    def _on_live_primary_changed(self, idx: int) -> None:
        if self._building_model_ui or idx < 0:
            return
        mid = str(self._live_primary_combo.itemData(idx) or "")
        if not mid or mid == MODEL_MANAGER.config.live_primary:
            return
        if self._agent and self._agent.is_running:
            ok, msg = self._agent.request_model_switch(mid, "Manual selection")
        else:
            ok, msg = MODEL_MANAGER.set_primary("live", mid, "Manual selection")
        if not ok:
            self._show_error(msg)
            self._refresh_model_ui()
            return
        self._persist_settings()

    def _on_rest_primary_changed(self, idx: int) -> None:
        if self._building_model_ui or idx < 0:
            return
        mid = str(self._rest_primary_combo.itemData(idx) or "")
        if not mid or mid == MODEL_MANAGER.config.rest_primary:
            return
        ok, msg = MODEL_MANAGER.set_primary("rest", mid, "Manual selection")
        if not ok:
            self._show_error(msg)
            self._refresh_model_ui()
            return
        self._persist_settings()

    def _move_fallback(self, track: str, delta: int) -> None:
        widget = self._live_fb_list if track == "live" else self._rest_fb_list
        cur = widget.currentItem()
        if cur is None:
            return
        mid = str(cur.data(Qt.ItemDataRole.UserRole) or "")
        if not mid:
            return
        MODEL_MANAGER.move_fallback(track, mid, delta)
        self._persist_settings()

    def _add_custom_model(self) -> None:
        raw = self._custom_model_input.text().strip()
        track = str(self._custom_model_track.currentData() or "rest")
        ok, msg = MODEL_MANAGER.add_custom_model(raw, track)
        if not ok:
            self._show_error(msg)
            return
        self._custom_model_input.clear()
        self._clear_error()
        self._persist_settings()
        QMessageBox.information(self, "Glider Models", f"Added custom {track.upper()} model: {msg}")

    def _check_models_availability(self) -> None:
        api_key = resolve_api_key()
        if not api_key:
            self._show_error("Add your Gemini API key before checking model availability.")
            self._switch_slot("keys")
            return
        self._model_check_btn.setEnabled(False)
        self._model_check_btn.setText("CHECKING...")

        import threading

        def _probe() -> None:
            ok, msg, _ = MODEL_MANAGER.check_availability(api_key)
            self._model_check_done.emit(ok, msg)

        threading.Thread(target=_probe, daemon=True).start()

    def _on_model_check_done(self, ok: bool, message: str) -> None:
        self._model_check_btn.setEnabled(True)
        self._model_check_btn.setText("CHECK MODELS")
        if not ok:
            self._show_error(message)
        else:
            self._clear_error()
            QMessageBox.information(self, "Glider Models", message)
        self._refresh_model_ui()

    def _on_model_switched(self, model_name: str, reason: str) -> None:
        self._append_log(write_log(f"MODEL SWITCH -> {model_name} ({reason})"))
        self._refresh_model_ui()
        if self._tray is not None:
            self._tray.showMessage(
                "Glider Model Switched",
                f"Active Model: {model_name}\nReason: {reason}",
                QSystemTrayIcon.MessageIcon.Information,
                4000,
            )

    def _save_custom_instructions(self) -> None:
        self._settings["custom_instructions"] = self._ci_edit.toPlainText().strip()
        save_settings(self._settings)
        self._clear_error()
        QMessageBox.information(self, "Glider", "Custom instructions saved.")

    def _open_app_cards_dialog(self) -> None:
        dlg = QDialog(self)
        dlg.setWindowTitle("Glider Teaching Memory — App Cards & style.md")
        dlg.resize(460, 480)
        dl = QVBoxLayout(dlg)
        dl.setContentsMargins(14, 14, 14, 14)
        dl.setSpacing(8)

        lbl_cards = QLabel("LEARNED APP CARDS (one rule per app — injected into Live agent)")
        lbl_cards.setObjectName("fieldLabel")
        dl.addWidget(lbl_cards)
        cards_list = QListWidget()
        cards_list.setFixedHeight(130)

        def _reload_cards() -> None:
            cards_list.clear()
            for k, v in APP_MEMORY.list_cards().items():
                cards_list.addItem(f"{k}: {v}")

        _reload_cards()
        dl.addWidget(cards_list)

        add_row = QHBoxLayout()
        app_in = QLineEdit()
        app_in.setPlaceholderText("app name (e.g. youtube)")
        app_in.setFixedWidth(130)
        rule_in = QLineEdit()
        rule_in.setPlaceholderText("concise rule or shortcut...")
        add_btn = QPushButton("SAVE")
        add_btn.setObjectName("actionBtn")
        add_btn.clicked.connect(
            lambda: (APP_MEMORY.save_card(app_in.text(), rule_in.text()), app_in.clear(), rule_in.clear(), _reload_cards())
        )
        add_row.addWidget(app_in)
        add_row.addWidget(rule_in, 1)
        add_row.addWidget(add_btn)
        dl.addLayout(add_row)

        lbl_style = QLabel("DRAWING STYLE RULES (style.md)")
        lbl_style.setObjectName("fieldLabel")
        dl.addWidget(lbl_style)
        style_edit = QTextEdit()
        style_edit.setFixedHeight(105)
        style_edit.setPlainText(APP_MEMORY.get_style_rules())
        dl.addWidget(style_edit)

        lbl_notes = QLabel("RECENT NOTETAKER LESSONS (sensitive windows redacted)")
        lbl_notes.setObjectName("fieldLabel")
        dl.addWidget(lbl_notes)
        notes_list = QListWidget()
        notes_list.setFixedHeight(85)
        lessons = APP_MEMORY.recent_lessons("", 8)
        if not lessons:
            notes_list.addItem("No recorded lessons yet.")
        else:
            for item in reversed(lessons):
                tag = "OK" if item.get("ok") else "FIX"
                notes_list.addItem(f"[{item.get('t')}] {tag} · {item.get('app')}: {item.get('lesson')}")
        dl.addWidget(notes_list)

        btn_row = QHBoxLayout()
        save_style = QPushButton("SAVE STYLE.MD")
        save_style.setObjectName("actionBtn")
        save_style.clicked.connect(lambda: (APP_MEMORY.save_style_rules(style_edit.toPlainText()), dlg.accept()))
        close_btn = QPushButton("CLOSE")
        close_btn.setObjectName("ghostBtn")
        close_btn.clicked.connect(dlg.reject)
        btn_row.addWidget(save_style)
        btn_row.addStretch(1)
        btn_row.addWidget(close_btn)
        dl.addLayout(btn_row)
        dlg.exec()

    def _toggle_key_visibility(self, checked: bool) -> None:
        self._key_input.setEchoMode(QLineEdit.EchoMode.Normal if checked else QLineEdit.EchoMode.Password)
        self._show_key_btn.setText("HIDE" if checked else "SHOW")

    def _save_api_key(self) -> None:
        raw = self._key_input.text().strip()
        if not raw:
            QMessageBox.warning(self, "Glider", "Please enter a Gemini API key first.")
            return
        try:
            save_custom_api_key(raw)
        except Exception as exc:
            self._show_error(f"Could not encrypt API key: {exc}")
            return
        self._key_input.clear()
        self._clear_error()
        self._refresh_key_status()

    def _clear_api_key(self) -> None:
        clear_custom_api_key()
        self._key_input.clear()
        self._refresh_key_status()

    def _refresh_key_status(self) -> None:
        p = _palette(self._dark_mode)
        custom = get_custom_api_key()
        default = get_default_api_key()
        if custom:
            self._key_badge.setText("● CUSTOM KEY")
            self._key_badge.setStyleSheet(
                f"color: {p['green']}; background: {p['green_bg']}; border: 2px solid {p['border']}; padding: 3px 8px;"
            )
            self._key_preview.setText(f"Active key: {masked_preview(custom)}")
            self._clear_key_btn.setText("USE BUILT-IN" if default else "CLEAR")
            self._clear_key_btn.setEnabled(True)
            self._home_key_tile.setText("● API KEY")
        elif default:
            self._key_badge.setText("● BUILT-IN")
            self._key_badge.setStyleSheet(
                f"color: {p['ink']}; background: {p['band']}; border: 2px solid {p['border']}; padding: 3px 8px;"
            )
            self._key_preview.setText(f"Active key: {masked_preview(default)}")
            self._clear_key_btn.setText("CLEAR")
            self._clear_key_btn.setEnabled(False)
            self._home_key_tile.setText("● API KEY")
        else:
            self._key_badge.setText("MISSING")
            self._key_badge.setStyleSheet(
                f"color: {p['red']}; background: {p['red_soft']}; border: 2px solid {p['border']}; padding: 3px 8px;"
            )
            self._key_preview.setText("Add your Gemini API key to start Glider.")
            self._clear_key_btn.setText("CLEAR")
            self._clear_key_btn.setEnabled(False)
            self._home_key_tile.setText("○ API KEY")

    def _show_error(self, message: str) -> None:
        self._error_banner.setText(message.upper() if len(message) < 60 else message)
        self._error_frame.setVisible(True)

    def _clear_error(self) -> None:
        self._error_banner.setText("")
        self._error_frame.setVisible(False)

    def _set_running_ui(self, running: bool) -> None:
        p = _palette(self._dark_mode)
        if running:
            self._status_pill.setText("● LIVE ACTIVE")
            self._status_pill.setStyleSheet(f"color: {p['red']}; font-weight: 900;")
            self._toggle_btn.setText("■  STOP GLIDER")
            self._toggle_btn.setObjectName("primaryStop")
            self._cmd_card.setVisible(True)
        else:
            self._status_pill.setText("● READY")
            self._status_pill.setStyleSheet(f"color: {p['green']}; font-weight: 900;")
            self._toggle_btn.setText("▶  START GLIDER")
            self._toggle_btn.setObjectName("primaryStart")
            self._cmd_card.setVisible(False)
        self._toggle_btn.style().unpolish(self._toggle_btn)
        self._toggle_btn.style().polish(self._toggle_btn)

    def _on_toggle_clicked(self) -> None:
        if self._agent and self._agent.is_running:
            self._stop_session()
        else:
            self._start_session()

    def _setup_tray(self) -> None:
        if not QSystemTrayIcon.isSystemTrayAvailable():
            return
        tray = QSystemTrayIcon(self.windowIcon(), self)
        tray.setToolTip("Glider Desktop")
        menu = QMenu(self)
        act_open = QAction("Open Glider", self)
        act_open.triggered.connect(self._restore_window)
        self._tray_toggle_act = QAction("Start Glider", self)
        self._tray_toggle_act.triggered.connect(self._on_toggle_clicked)
        self._tray_mute_act = QAction("Mute Mic (Ctrl+Alt+M)", self)
        self._tray_mute_act.triggered.connect(self._toggle_mic_mute)
        act_clear = QAction("Clear Drawings", self)
        act_clear.triggered.connect(self._overlay.clear_shapes)
        act_quit = QAction("Quit Glider", self)
        act_quit.triggered.connect(self._quit_app)
        menu.addAction(act_open)
        menu.addSeparator()
        menu.addAction(self._tray_toggle_act)
        menu.addAction(self._tray_mute_act)
        menu.addAction(act_clear)
        menu.addSeparator()
        menu.addAction(act_quit)
        tray.setContextMenu(menu)
        tray.activated.connect(
            lambda reason: self._restore_window()
            if reason == QSystemTrayIcon.ActivationReason.DoubleClick
            else None
        )
        tray.show()
        self._tray = tray

    def _toggle_mic_mute(self) -> None:
        if self._agent and self._agent.is_running:
            self._agent.toggle_mic_muted()

    def _sync_mic_ui(self, muted: bool) -> None:
        self._mute_btn.setChecked(muted)
        self._mute_btn.setText("Unmute Mic" if muted else "Mute Mic")
        if self._tray is not None:
            self._tray_mute_act.setText("Unmute Mic (Ctrl+Alt+M)" if muted else "Mute Mic (Ctrl+Alt+M)")

    def _quit_app(self) -> None:
        self._quitting = True
        MODEL_MANAGER.remove_listener(self._on_model_manager_changed)
        if self._agent and self._agent.is_running:
            self._agent.stop()
        self._overlay.hide()
        if self._tray is not None:
            self._tray.hide()
        QApplication.quit()

    def _start_session(self) -> None:
        self._clear_error()
        api_key = resolve_api_key()
        if not api_key:
            self._show_error("Gemini API key is missing. Add one in the KEY slot.")
            self._switch_slot("keys")
            return

        self._persist_settings()
        self._settings["custom_instructions"] = self._ci_edit.toPlainText().strip()
        save_settings(self._settings)

        agent = GliderLiveAgent(
            api_key=api_key,
            speak_replies=self._chk_speak.isChecked(),
            share_screen=self._chk_screen.isChecked(),
            teaching_mode=self._chk_teach.isChecked(),
            thinking_mode=self._chk_think.isChecked(),
            confirm_sensitive=self._chk_confirm.isChecked(),
            stream_mode=self._current_stream_mode(),
            speed_mode=self._current_speed(),
            voice_name=str(self._settings.get("voice_name", "Puck")),
            custom_instructions=str(self._settings.get("custom_instructions", "")),
        )
        agent.bubble_changed.connect(self._overlay.set_bubble)
        agent.cursor_moved.connect(self._overlay.move_cursor)
        agent.shape_added.connect(self._overlay.add_shape)
        agent.shapes_cleared.connect(self._overlay.clear_shapes)
        agent.shape_restyled.connect(self._overlay.restyle_shapes)
        agent.mic_mute_changed.connect(self._sync_mic_ui)
        agent.focus_launcher_requested.connect(self._restore_and_focus_cmd)
        agent.error_occurred.connect(self._on_agent_error)
        agent.session_stopped.connect(self._on_session_stopped)
        agent.log_event.connect(self._append_log)
        agent.stats_changed.connect(self._update_stats)
        agent.history_changed.connect(self._update_history_ui)
        agent.model_switched.connect(self._on_model_switched)

        self._log_box.clear()
        self._sync_mic_ui(False)
        self._agent = agent
        self._last_actions = agent.actions
        self._update_history_ui(agent.get_history())
        self._overlay.show()
        self._set_running_ui(True)
        if self._tray is not None:
            self._tray_toggle_act.setText("Stop Glider")
        agent.start()
        self.showMinimized()

    def _refresh_history_ui(self) -> None:
        if self._agent is not None:
            self._update_history_ui(self._agent.get_history())
        else:
            self._update_history_ui(self._history_entries)

    def _update_history_ui(self, entries: list) -> None:
        p = _palette(self._dark_mode)
        self._history_entries = list(entries)
        done_n = sum(1 for e in entries if e.get("status") == "completed")
        fail_n = sum(1 for e in entries if e.get("status") == "failed")
        pend_n = sum(1 for e in entries if e.get("status") == "pending")
        self._history_summary.setText(f"✓ {done_n}  ·  ✗ {fail_n}  ·  ⏳ {pend_n}")

        actions_ref = self._agent.actions if self._agent is not None else self._last_actions
        undo_n = actions_ref.undo_stack_count() if actions_ref is not None else 0
        self._undo_btn.setText(f"UNDO LAST ({undo_n})" if undo_n > 0 else "UNDO LAST")

        pending_item = next((e for e in reversed(entries) if e.get("status") == "pending"), None)
        if pending_item is not None and self._agent is not None:
            self._pending_entry_id = int(pending_item.get("id", -1))
            desc = pending_item.get("detail") or pending_item.get("tool", "")
            self._pending_label.setText(f"PENDING [{pending_item.get('t', '')}]: {desc}")
            self._pending_bar.setVisible(True)
        else:
            self._pending_entry_id = None
            self._pending_bar.setVisible(False)

        self._history_list.clear()
        if not entries:
            item = QListWidgetItem("Completed, failed, and pending actions will appear here with timestamps.")
            item.setForeground(QColor(p["muted"]))
            self._history_list.addItem(item)
            return

        color_map = {
            "completed": QColor(p["green"]),
            "failed": QColor(p["red"]),
            "pending": QColor("#B45309" if not self._dark_mode else "#F5B400"),
            "cancelled": QColor(p["muted"]),
        }
        badge_map = {
            "completed": "DONE",
            "failed": "FAIL",
            "pending": "WAIT",
            "cancelled": "CANCEL",
        }
        for entry in reversed(entries[-20:]):
            status = str(entry.get("status", "completed"))
            detail = str(entry.get("detail", "")).strip()
            tool = str(entry.get("tool", ""))
            text = f"[{entry.get('t', '')}] {badge_map.get(status, status.upper())} · {tool}"
            if detail:
                text += f" — {detail}"
            item = QListWidgetItem(text)
            item.setForeground(color_map.get(status, QColor(p["ink"])))
            self._history_list.addItem(item)

    def _undo_last_action(self) -> None:
        if self._agent is not None:
            res = self._agent.undo_last()
        elif self._last_actions is not None:
            res = self._last_actions.undo_last_file_move()
            self._refresh_history_ui()
        else:
            res = {"status": "nothing_to_undo"}
        status = res.get("status", "")
        if status == "undone_move":
            QMessageBox.information(
                self,
                "Glider Undo",
                f"Restored {res.get('restoredCount', 1)} file(s): {res.get('label', 'file move')}",
            )
        elif status == "sent_ctrl_z":
            self._append_log(write_log("UNDO: sent Ctrl+Z"))
        elif res.get("error"):
            self._show_error(f"Undo failed: {res.get('error')}")
        else:
            QMessageBox.information(self, "Glider Undo", "No file moves available to undo.")

    def _approve_pending_action(self) -> None:
        if self._agent is not None and self._pending_entry_id is not None:
            self._agent.approve_pending(self._pending_entry_id)

    def _dismiss_pending_action(self) -> None:
        if self._agent is not None and self._pending_entry_id is not None:
            self._agent.dismiss_pending(self._pending_entry_id)

    def _clear_task_history(self) -> None:
        if self._agent is not None:
            self._agent.clear_history()
        else:
            self._history_entries.clear()
            self._update_history_ui([])

    def _restore_and_focus_cmd(self) -> None:
        self._restore_window()
        self._switch_slot("home")
        if self._cmd_card.isVisible():
            self._cmd_input.setFocus()

    def _append_log(self, line: str) -> None:
        self._log_box.appendPlainText(line)
        sb = self._log_box.verticalScrollBar()
        sb.setValue(sb.maximum())

    def _update_stats(self, data: dict) -> None:
        admin_txt = "Yes" if is_admin() else "No"
        teach = " | TEACHING ON" if data.get("teaching") else ""
        res = data.get("res", "Auto")
        mic = "MUTED" if data.get("mic_muted") else "LIVE"
        elapsed = int(data.get("elapsed", 0))
        mm, ss = divmod(elapsed, 60)
        conn_ms = data.get("connect_ms", 0)
        resp_ms = data.get("resp_ms", 0)
        failed = data.get("failed", 0)
        perf = f"  |  WS: {conn_ms}ms" if conn_ms else ""
        if resp_ms:
            perf += f"  |  Resp: {resp_ms}ms"
        if failed:
            perf += f"  |  Fail: {failed}"
        self._stats_label.setText(
            f"{mm:02d}:{ss:02d}  |  {data.get('model', '—')}  |  {res}  |  "
            f"Mic: {mic}  |  Frames: {data.get('frames', 0)}  |  Actions: {data.get('tools', 0)}"
            f"{perf}  |  Admin: {admin_txt}{teach}"
        )

    def _run_mouse_test(self) -> None:
        self._clear_error()
        report = DesktopActions(self._current_speed()).run_self_test()
        for line in report.splitlines():
            self._append_log(write_log(f"TEST: {line}"))
        if "BLOCKED" in report or "FAIL" in report:
            self._show_error("Self-test found an issue — check the log box below.")
        QMessageBox.information(self, "Glider Self-Test", report)

    def _run_youtube_test(self) -> None:
        self._clear_error()
        res = DesktopActions(self._current_speed()).open_url("https://www.youtube.com")
        self._append_log(write_log(f"TEST YouTube -> {res}"))
        if res.startswith("error:"):
            self._show_error(f"Could not open YouTube: {res}")

    def _open_log_file(self) -> None:
        if not LOG_PATH.exists():
            write_log("Log initialized")
        try:
            if sys.platform == "win32":
                os.startfile(str(LOG_PATH))  # type: ignore[attr-defined]
            else:
                QMessageBox.information(self, "Glider Log Path", str(LOG_PATH))
        except Exception as exc:
            self._show_error(f"Could not open log: {exc}")

    def _stop_session(self) -> None:
        if self._agent:
            self._agent.stop()
        self._overlay.hide()
        self._set_running_ui(False)
        if self._tray is not None:
            self._tray_toggle_act.setText("Start Glider")
        self._sync_mic_ui(False)
        self._restore_window()

    def _on_agent_error(self, message: str) -> None:
        self._show_error(message)
        self._append_log(write_log(f"ERROR: {message}"))
        self._overlay.set_bubble("Error — check Glider")
        self._restore_window()

    def _on_session_stopped(self) -> None:
        self._overlay.hide()
        self._set_running_ui(False)
        if self._tray is not None:
            self._tray_toggle_act.setText("Start Glider")
        self._sync_mic_ui(False)
        self._agent = None
        self._refresh_history_ui()
        self._refresh_model_ui()
        if not self._quitting:
            self._restore_window()

    def _restore_window(self) -> None:
        if self.isMinimized():
            self.showNormal()
        self.show()
        self.raise_()
        self.activateWindow()

    def _send_live_command(self) -> None:
        text = self._cmd_input.text().strip()
        if not text:
            return
        # Zero-latency local/offline fast-path (10–50ms, works even without internet or active WS!)
        try:
            from offline_router import try_execute_local
            actions_obj = self._agent.actions if self._agent is not None else DesktopActions(self._current_speed())
            clear_cb = self._overlay.clear_shapes if self._agent is not None else None
            local = try_execute_local(text, actions_obj, on_clear_drawings=clear_cb)
            if local and local.get("handled"):
                summary = str(local.get("summary", "Done"))
                self._append_log(write_log(f"FAST-PATH ({'OFFLINE' if local.get('offline') else 'DIRECT'}): {text} -> {summary}"))
                if self._agent and self._agent.is_running:
                    self._overlay.set_bubble(summary[:28])
                self._cmd_input.clear()
                return
        except Exception:
            pass
        if self._agent and self._agent.is_running:
            self._agent.send_text(text)
            self._cmd_input.clear()

    def _on_check_updates(self) -> None:
        self._ver_lbl.setText("Checking GitHub Releases...")
        QApplication.processEvents()
        try:
            from updater import APP_VERSION, check_for_update, download_and_install_update
            info, err = check_for_update()
            if err:
                self._ver_lbl.setText(f"Version: v{APP_VERSION}")
                QMessageBox.information(self, "Glider Updates", err)
                return
            if info is None:
                self._ver_lbl.setText(f"Version: v{APP_VERSION} (Up to date)")
                QMessageBox.information(self, "Glider Updates", f"You are already on the latest version (v{APP_VERSION}).")
                return
            ver = info.get("version", "new")
            ans = QMessageBox.question(
                self,
                "Update Available",
                f"Glider v{ver} is available!\n\n{info.get('notes', '')}\n\nDownload and update in place now?",
            )
            if ans != QMessageBox.StandardButton.Yes:
                self._ver_lbl.setText(f"Version: v{APP_VERSION} (v{ver} available)")
                return
            self._ver_lbl.setText(f"Downloading v{ver}...")
            QApplication.processEvents()
            ok, msg = download_and_install_update(
                info,
                on_progress=lambda p: (self._ver_lbl.setText(f"Downloading v{ver}... {p}%"), QApplication.processEvents()),
            )
            if ok:
                QMessageBox.information(self, "Installing Update", msg)
                self._quit_app()
            else:
                self._ver_lbl.setText(f"Version: v{APP_VERSION}")
                QMessageBox.warning(self, "Update Failed", msg)
        except Exception as exc:
            QMessageBox.warning(self, "Update Error", str(exc))

    def closeEvent(self, event) -> None:  # type: ignore[override]
        # While active, closing the window minimizes to the Windows taskbar tray (Skydive behavior).
        if not self._quitting and self._tray is not None and self._agent and self._agent.is_running:
            event.ignore()
            self.hide()
            return
        MODEL_MANAGER.remove_listener(self._on_model_manager_changed)
        if self._agent and self._agent.is_running:
            self._agent.stop()
        self._overlay.hide()
        super().closeEvent(event)


def main() -> int:
    # Set Per-Monitor DPI Awareness v2 BEFORE Qt so mss, Win32 mouse input, and UI share exact pixels
    enable_dpi_awareness()
    if sys.platform == "win32":
        os.environ.setdefault("QT_ENABLE_HIGHDPI_SCALING", "1")
    app = QApplication(sys.argv)
    app.setApplicationName("Glider Desktop")
    win = GliderMainWindow()
    win.show()
    return app.exec()


if __name__ == "__main__":
    raise SystemExit(main())
