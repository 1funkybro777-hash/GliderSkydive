"""
Glider Desktop — native Windows companion to Glider Android.

PySide6 launcher styled to match Glider's deep-navy / cobalt / electric-blue
brand palette and wings logo. Starts the background Gemini Live 1 agent with
a minimal click-through overlay (red ● 00:00 stop pill + smooth vector canvas
+ gliding cursor bubble), DPAPI-encrypted API key storage, and zero media
retention.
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
    QFrame,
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
from live_agent import LOG_PATH, GliderLiveAgent, write_log
from model_manager import MODEL_MANAGER
from overlay import GliderDesktopOverlay


def _resource_path(relative: str) -> Path:
    """Resolves bundled asset paths both in dev mode and inside PyInstaller EXE."""
    base = getattr(sys, "_MEIPASS", None)
    if base:
        return Path(base) / relative
    return Path(__file__).resolve().parent / relative


APP_QSS = """
QMainWindow, QWidget#rootWidget {
    background-color: #EEF3FB;
}
QScrollArea {
    border: none;
    background: transparent;
}
QWidget#scrollBody {
    background: transparent;
}
QFrame#heroCard {
    background: qlineargradient(
        x1: 0, y1: 0, x2: 1, y2: 1,
        stop: 0 #071B38,
        stop: 0.6 #0B2A5B,
        stop: 1 #0E3B7E
    );
    border-radius: 20px;
}
QFrame#card {
    background-color: #FFFFFF;
    border: 1px solid #DCE5F4;
    border-radius: 16px;
}
QLabel#heroTitle {
    color: #FFFFFF;
    font-size: 24px;
    font-weight: 800;
}
QLabel#heroSub {
    color: #B9D4FF;
    font-size: 12px;
}
QLabel#sectionTitle {
    color: #0B1F3A;
    font-size: 14px;
    font-weight: 700;
}
QLabel#muted {
    color: #5C6F8C;
    font-size: 11px;
}
QLabel#fieldLabel {
    color: #243855;
    font-size: 12px;
    font-weight: 600;
}
QLabel#privacyNote {
    color: #047857;
    background-color: #ECFDF5;
    border: 1px solid #A7F3D0;
    border-radius: 10px;
    padding: 7px 10px;
    font-size: 11px;
    font-weight: 600;
}
QLabel#errorBanner {
    color: #991B1B;
    background-color: #FEF2F2;
    border: 1px solid #FECACA;
    border-radius: 10px;
    padding: 8px 12px;
    font-size: 12px;
    font-weight: 600;
}
QPushButton#primaryStart {
    background: qlineargradient(
        x1: 0, y1: 0, x2: 1, y2: 0,
        stop: 0 #005AE0,
        stop: 1 #0088FF
    );
    color: #FFFFFF;
    border: none;
    border-radius: 13px;
    font-size: 15px;
    font-weight: 800;
    padding: 13px 20px;
}
QPushButton#primaryStart:hover {
    background: qlineargradient(
        x1: 0, y1: 0, x2: 1, y2: 0,
        stop: 0 #004EC4,
        stop: 1 #0077E6
    );
}
QPushButton#primaryStop {
    background-color: #DC2626;
    color: #FFFFFF;
    border: none;
    border-radius: 13px;
    font-size: 15px;
    font-weight: 800;
    padding: 13px 20px;
}
QPushButton#primaryStop:hover {
    background-color: #B91C1C;
}
QPushButton#segBtn {
    background-color: #F1F5FC;
    color: #365075;
    border: 1px solid #D5E0F2;
    border-radius: 10px;
    padding: 8px 10px;
    font-size: 12px;
    font-weight: 600;
}
QPushButton#segBtn:checked {
    background-color: #005AE0;
    color: #FFFFFF;
    border: 1px solid #005AE0;
}
QPushButton#actionBtn {
    background-color: #0B2A5B;
    color: #FFFFFF;
    border: none;
    border-radius: 10px;
    padding: 8px 14px;
    font-size: 12px;
    font-weight: 700;
}
QPushButton#actionBtn:hover {
    background-color: #005AE0;
}
QPushButton#ghostBtn {
    background-color: #F1F5FC;
    color: #243855;
    border: 1px solid #D5E0F2;
    border-radius: 10px;
    padding: 8px 12px;
    font-size: 12px;
    font-weight: 600;
}
QPushButton#ghostBtn:hover {
    background-color: #E4ECF9;
}
QLineEdit, QTextEdit {
    background-color: #F8FAFE;
    color: #0B1F3A;
    border: 1px solid #CFDBEF;
    border-radius: 10px;
    padding: 8px 10px;
    font-size: 12px;
}
QLineEdit:focus, QTextEdit:focus {
    border: 1.5px solid #0088FF;
    background-color: #FFFFFF;
}
QCheckBox {
    color: #1B2E4B;
    font-size: 13px;
    font-weight: 600;
    spacing: 10px;
}
QCheckBox::indicator {
    width: 18px;
    height: 18px;
    border-radius: 5px;
    border: 1.5px solid #9DB3D6;
    background: #F8FAFE;
}
QCheckBox::indicator:checked {
    background: #005AE0;
    border-color: #005AE0;
}
QLabel#footer {
    color: #5C6F8C;
    font-size: 11px;
    font-weight: 600;
}
"""


def _rounded_logo_pixmap(path: Path, size: int = 58) -> QPixmap:
    out = QPixmap(size, size)
    out.fill(Qt.GlobalColor.transparent)
    painter = QPainter(out)
    painter.setRenderHint(QPainter.RenderHint.Antialiasing, True)
    clip = QPainterPath()
    clip.addRoundedRect(0, 0, size, size, 14, 14)
    painter.setClipPath(clip)
    painter.fillRect(0, 0, size, size, QColor("#FFFFFF"))
    if path.exists():
        src = QPixmap(str(path))
        if not src.isNull():
            pad = 6
            scaled = src.scaled(
                QSize(size - pad * 2, size - pad * 2),
                Qt.AspectRatioMode.KeepAspectRatio,
                Qt.TransformationMode.SmoothTransformation,
            )
            x = (size - scaled.width()) // 2
            y = (size - scaled.height()) // 2
            painter.drawPixmap(x, y, scaled)
    painter.end()
    return out


class GliderMainWindow(QMainWindow):
    _model_refresh_requested = Signal()
    _model_check_done = Signal(bool, str)

    def __init__(self) -> None:
        super().__init__()
        self.setWindowTitle("Glider Desktop")
        self.setMinimumSize(460, 680)
        self.resize(490, 780)

        icon_path = _resource_path("assets/glider.ico")
        if icon_path.exists():
            self.setWindowIcon(QIcon(str(icon_path)))

        self._settings = load_settings()
        MODEL_MANAGER.load_from_settings(self._settings)
        self._agent: Optional[GliderLiveAgent] = None
        self._last_actions: Optional[DesktopActions] = None
        self._history_entries: list[dict] = []
        self._pending_entry_id: Optional[int] = None
        self._building_model_ui = False
        self._overlay = GliderDesktopOverlay(on_stop=self._stop_session)
        self._quitting = False
        self._tray: Optional[QSystemTrayIcon] = None

        self._model_refresh_requested.connect(self._refresh_model_ui)
        self._model_check_done.connect(self._on_model_check_done)
        MODEL_MANAGER.add_listener(self._on_model_manager_changed)

        self._build_ui()
        self._setup_tray()
        self._refresh_key_status()
        self._refresh_model_ui()
        self._set_running_ui(False)

    def _build_ui(self) -> None:
        root = QWidget()
        root.setObjectName("rootWidget")
        root_layout = QVBoxLayout(root)
        root_layout.setContentsMargins(0, 0, 0, 0)

        scroll = QScrollArea()
        scroll.setWidgetResizable(True)
        body = QWidget()
        body.setObjectName("scrollBody")
        layout = QVBoxLayout(body)
        layout.setContentsMargins(16, 16, 16, 16)
        layout.setSpacing(12)

        # ── Hero header ──────────────────────────────────────────────────────
        hero = QFrame()
        hero.setObjectName("heroCard")
        hero_l = QVBoxLayout(hero)
        hero_l.setContentsMargins(18, 18, 18, 18)
        hero_l.setSpacing(12)

        top_row = QHBoxLayout()
        top_row.setSpacing(12)

        logo_lbl = QLabel()
        logo_lbl.setFixedSize(58, 58)
        logo_lbl.setPixmap(_rounded_logo_pixmap(_resource_path("assets/glider_mark.png"), 58))
        top_row.addWidget(logo_lbl)

        title_col = QVBoxLayout()
        title_col.setSpacing(2)
        title = QLabel("Glider Desktop")
        title.setObjectName("heroTitle")
        sub = QLabel("Live vision, voice & autonomous Windows control")
        sub.setObjectName("heroSub")
        title_col.addWidget(title)
        title_col.addWidget(sub)
        top_row.addLayout(title_col, 1)

        self._status_pill = QLabel("● Ready")
        self._status_pill.setFont(QFont("Segoe UI", 9, QFont.Weight.Bold))
        self._status_pill.setAlignment(Qt.AlignmentFlag.AlignCenter)
        self._status_pill.setFixedHeight(26)
        top_row.addWidget(self._status_pill, 0, Qt.AlignmentFlag.AlignTop)

        hero_l.addLayout(top_row)

        self._hero_model_pill = QLabel("Active Model: Gemini 4 Live")
        self._hero_model_pill.setStyleSheet(
            "color: #DCEBFF; background: rgba(255,255,255,0.12); border-radius: 9px; "
            "padding: 5px 10px; font-size: 11px; font-weight: 600;"
        )
        hero_l.addWidget(self._hero_model_pill)

        self._toggle_btn = QPushButton("Start Glider")
        self._toggle_btn.setObjectName("primaryStart")
        self._toggle_btn.setCursor(Qt.CursorShape.PointingHandCursor)
        self._toggle_btn.clicked.connect(self._on_toggle_clicked)
        hero_l.addWidget(self._toggle_btn)

        layout.addWidget(hero)

        # ── Inline error banner (hidden unless an error occurs) ──────────────
        self._error_banner = QLabel("")
        self._error_banner.setObjectName("errorBanner")
        self._error_banner.setWordWrap(True)
        self._error_banner.setVisible(False)
        layout.addWidget(self._error_banner)

        # ── Active-only live command box ─────────────────────────────────────
        self._cmd_card = QFrame()
        self._cmd_card.setObjectName("card")
        cmd_l = QVBoxLayout(self._cmd_card)
        cmd_l.setContentsMargins(14, 12, 14, 12)
        cmd_l.setSpacing(8)
        cmd_title = QLabel("Send live command")
        cmd_title.setObjectName("sectionTitle")
        cmd_l.addWidget(cmd_title)

        cmd_row = QHBoxLayout()
        cmd_row.setSpacing(8)
        self._cmd_input = QLineEdit()
        self._cmd_input.setPlaceholderText("e.g. YouTube par funny video chala do")
        self._cmd_input.returnPressed.connect(self._send_live_command)
        send_btn = QPushButton("Send")
        send_btn.setObjectName("actionBtn")
        send_btn.setCursor(Qt.CursorShape.PointingHandCursor)
        send_btn.clicked.connect(self._send_live_command)
        cmd_row.addWidget(self._cmd_input, 1)
        cmd_row.addWidget(send_btn)
        self._mute_btn = QPushButton("Mute Mic")
        self._mute_btn.setObjectName("ghostBtn")
        self._mute_btn.setCheckable(True)
        self._mute_btn.setCursor(Qt.CursorShape.PointingHandCursor)
        self._mute_btn.clicked.connect(self._toggle_mic_mute)
        cmd_row.addWidget(self._mute_btn)
        cmd_l.addLayout(cmd_row)
        self._cmd_card.setVisible(False)
        layout.addWidget(self._cmd_card)

        # ── Controls & Preferences card ──────────────────────────────────────
        pref_card = QFrame()
        pref_card.setObjectName("card")
        pref_l = QVBoxLayout(pref_card)
        pref_l.setContentsMargins(16, 14, 16, 14)
        pref_l.setSpacing(10)

        pref_title = QLabel("Agent Settings")
        pref_title.setObjectName("sectionTitle")
        pref_l.addWidget(pref_title)

        self._chk_speak = QCheckBox("Speak replies (24 kHz voice output)")
        self._chk_speak.setChecked(bool(self._settings.get("speak_replies", True)))
        self._chk_speak.toggled.connect(self._persist_settings)
        pref_l.addWidget(self._chk_speak)

        self._chk_screen = QCheckBox("Live screen vision (adaptive up to native res, RAM-only)")
        self._chk_screen.setChecked(bool(self._settings.get("share_screen", True)))
        self._chk_screen.toggled.connect(self._persist_settings)
        pref_l.addWidget(self._chk_screen)

        self._chk_teach = QCheckBox("Teaching Mode (OFF = full mouse & app control)")
        self._chk_teach.setChecked(bool(self._settings.get("teaching_mode", False)))
        self._chk_teach.toggled.connect(self._persist_settings)
        pref_l.addWidget(self._chk_teach)

        self._chk_confirm = QCheckBox("Confirm destructive actions (move files, settings, uninstall, risky)")
        self._chk_confirm.setChecked(bool(self._settings.get("confirm_sensitive", True)))
        self._chk_confirm.toggled.connect(self._persist_settings)
        pref_l.addWidget(self._chk_confirm)

        self._chk_think = QCheckBox("Thinking Mode (Beta — keep OFF for reliable actions)")
        self._chk_think.setChecked(bool(self._settings.get("thinking_mode", False)))
        self._chk_think.toggled.connect(self._persist_settings)
        pref_l.addWidget(self._chk_think)

        res_lbl = QLabel("Screen resolution (adapts automatically to network speed)")
        res_lbl.setObjectName("fieldLabel")
        pref_l.addWidget(res_lbl)

        res_row = QHBoxLayout()
        res_row.setSpacing(6)
        self._stream_group = QButtonGroup(self)
        self._stream_group.setExclusive(True)
        current_stream = str(self._settings.get("stream_mode", "auto")).lower()
        self._stream_buttons: dict[str, QPushButton] = {}
        for key, label in (("auto", "Auto (Max)"), ("native", "Native"), ("1280", "1280p"), ("960", "960p")):
            btn = QPushButton(label)
            btn.setObjectName("segBtn")
            btn.setCheckable(True)
            btn.setCursor(Qt.CursorShape.PointingHandCursor)
            btn.setChecked(key == current_stream)
            btn.clicked.connect(lambda _checked, k=key: self._set_stream_mode(k))
            self._stream_group.addButton(btn)
            self._stream_buttons[key] = btn
            res_row.addWidget(btn)
        if not any(b.isChecked() for b in self._stream_buttons.values()):
            self._stream_buttons["auto"].setChecked(True)
        pref_l.addLayout(res_row)

        speed_lbl = QLabel("Cursor & action speed")
        speed_lbl.setObjectName("fieldLabel")
        pref_l.addWidget(speed_lbl)

        speed_row = QHBoxLayout()
        speed_row.setSpacing(6)
        self._speed_group = QButtonGroup(self)
        self._speed_group.setExclusive(True)
        current_speed = str(self._settings.get("speed_mode", "balanced")).lower()
        self._speed_buttons: dict[str, QPushButton] = {}
        for key, label in (("deliberate", "Deliberate"), ("balanced", "Balanced"), ("fast", "Fast")):
            btn = QPushButton(label)
            btn.setObjectName("segBtn")
            btn.setCheckable(True)
            btn.setCursor(Qt.CursorShape.PointingHandCursor)
            btn.setChecked(key == current_speed)
            btn.clicked.connect(lambda _checked, k=key: self._set_speed(k))
            self._speed_group.addButton(btn)
            self._speed_buttons[key] = btn
            speed_row.addWidget(btn)
        if not any(b.isChecked() for b in self._speed_buttons.values()):
            self._speed_buttons["balanced"].setChecked(True)
        pref_l.addLayout(speed_row)

        ci_lbl = QLabel("Custom instructions (saved across sessions)")
        ci_lbl.setObjectName("fieldLabel")
        pref_l.addWidget(ci_lbl)

        self._ci_edit = QTextEdit()
        self._ci_edit.setPlaceholderText("e.g. Reply in Hindi, prefer Chrome for web links...")
        self._ci_edit.setFixedHeight(68)
        self._ci_edit.setPlainText(str(self._settings.get("custom_instructions", "")))
        pref_l.addWidget(self._ci_edit)

        ci_row = QHBoxLayout()
        ci_row.addStretch(1)
        save_ci_btn = QPushButton("Save instructions")
        save_ci_btn.setObjectName("actionBtn")
        save_ci_btn.setCursor(Qt.CursorShape.PointingHandCursor)
        save_ci_btn.clicked.connect(self._save_custom_instructions)
        ci_row.addWidget(save_ci_btn)
        pref_l.addLayout(ci_row)

        privacy = QLabel(
            "Zero media retention — frames & audio stay in RAM only. "
            "Stop: red pill, Ctrl+Shift+X, or double Esc.  Mute mic: Ctrl+Alt+M.  Type/focus: Ctrl+Alt+Space."
        )
        privacy.setObjectName("privacyNote")
        privacy.setWordWrap(True)
        pref_l.addWidget(privacy)

        layout.addWidget(pref_card)

        # ── Model Settings & Automatic Fallback card ─────────────────────────
        model_card = QFrame()
        model_card.setObjectName("card")
        model_l = QVBoxLayout(model_card)
        model_l.setContentsMargins(16, 14, 16, 14)
        model_l.setSpacing(8)

        m_header = QHBoxLayout()
        m_title = QLabel("Model Settings & Fallback")
        m_title.setObjectName("sectionTitle")
        self._model_check_btn = QPushButton("Check Models")
        self._model_check_btn.setObjectName("ghostBtn")
        self._model_check_btn.setCursor(Qt.CursorShape.PointingHandCursor)
        self._model_check_btn.clicked.connect(self._check_models_availability)
        m_header.addWidget(m_title)
        m_header.addStretch(1)
        m_header.addWidget(self._model_check_btn)
        model_l.addLayout(m_header)

        self._active_live_lbl = QLabel("Active Model: Gemini 4 Live")
        self._active_live_lbl.setStyleSheet(
            "color: #0B2A5B; background: #EFF6FF; border: 1px solid #BFDBFE; "
            "border-radius: 9px; padding: 6px 10px; font-size: 12px; font-weight: 700;"
        )
        self._active_live_lbl.setWordWrap(True)
        model_l.addWidget(self._active_live_lbl)

        self._active_rest_lbl = QLabel("Vision / Sketch Model: Gemini Helium")
        self._active_rest_lbl.setObjectName("muted")
        self._active_rest_lbl.setWordWrap(True)
        model_l.addWidget(self._active_rest_lbl)

        self._chk_auto_fallback = QCheckBox("Automatic fallback on quota / 429 / outage")
        self._chk_auto_fallback.setChecked(bool(MODEL_MANAGER.config.auto_fallback))
        self._chk_auto_fallback.toggled.connect(self._on_auto_fallback_toggled)
        model_l.addWidget(self._chk_auto_fallback)

        self._chk_auto_return = QCheckBox("Auto-return to primary model when idle & available")
        self._chk_auto_return.setChecked(bool(MODEL_MANAGER.config.auto_return_primary))
        self._chk_auto_return.toggled.connect(self._on_auto_return_toggled)
        model_l.addWidget(self._chk_auto_return)

        live_sec_lbl = QLabel("Live Voice & Screen Models (BidiGenerateContent WS · Audio · Video · Tools)")
        live_sec_lbl.setObjectName("fieldLabel")
        live_sec_lbl.setWordWrap(True)
        model_l.addWidget(live_sec_lbl)

        self._live_primary_combo = QComboBox()
        self._live_primary_combo.currentIndexChanged.connect(self._on_live_primary_changed)
        model_l.addWidget(self._live_primary_combo)

        live_fb_row = QHBoxLayout()
        live_fb_row.setSpacing(6)
        self._live_fb_list = QListWidget()
        self._live_fb_list.setFixedHeight(78)
        self._live_fb_list.setStyleSheet(
            "QListWidget { background: #F8FAFE; border: 1px solid #DCE5F4; border-radius: 8px; font-size: 11px; color: #0B1F3A; }"
        )
        live_fb_btns = QVBoxLayout()
        live_fb_btns.setSpacing(4)
        live_up = QPushButton("↑")
        live_up.setObjectName("ghostBtn")
        live_up.setFixedWidth(34)
        live_up.clicked.connect(lambda: self._move_fallback("live", -1))
        live_dn = QPushButton("↓")
        live_dn.setObjectName("ghostBtn")
        live_dn.setFixedWidth(34)
        live_dn.clicked.connect(lambda: self._move_fallback("live", 1))
        live_fb_btns.addWidget(live_up)
        live_fb_btns.addWidget(live_dn)
        live_fb_row.addWidget(self._live_fb_list, 1)
        live_fb_row.addLayout(live_fb_btns)
        model_l.addLayout(live_fb_row)

        rest_sec_lbl = QLabel("Vision, Verify & Sketch Models (REST generateContent — Helium / Hydrogen)")
        rest_sec_lbl.setObjectName("fieldLabel")
        rest_sec_lbl.setWordWrap(True)
        model_l.addWidget(rest_sec_lbl)

        rest_note = QLabel("Note: Google AI Studio lists Helium & Hydrogen as REST-only (no Live WebSocket audio).")
        rest_note.setObjectName("muted")
        rest_note.setWordWrap(True)
        model_l.addWidget(rest_note)

        self._rest_primary_combo = QComboBox()
        self._rest_primary_combo.currentIndexChanged.connect(self._on_rest_primary_changed)
        model_l.addWidget(self._rest_primary_combo)

        rest_fb_row = QHBoxLayout()
        rest_fb_row.setSpacing(6)
        self._rest_fb_list = QListWidget()
        self._rest_fb_list.setFixedHeight(78)
        self._rest_fb_list.setStyleSheet(
            "QListWidget { background: #F8FAFE; border: 1px solid #DCE5F4; border-radius: 8px; font-size: 11px; color: #0B1F3A; }"
        )
        rest_fb_btns = QVBoxLayout()
        rest_fb_btns.setSpacing(4)
        rest_up = QPushButton("↑")
        rest_up.setObjectName("ghostBtn")
        rest_up.setFixedWidth(34)
        rest_up.clicked.connect(lambda: self._move_fallback("rest", -1))
        rest_dn = QPushButton("↓")
        rest_dn.setObjectName("ghostBtn")
        rest_dn.setFixedWidth(34)
        rest_dn.clicked.connect(lambda: self._move_fallback("rest", 1))
        rest_fb_btns.addWidget(rest_up)
        rest_fb_btns.addWidget(rest_dn)
        rest_fb_row.addWidget(self._rest_fb_list, 1)
        rest_fb_row.addLayout(rest_fb_btns)
        model_l.addLayout(rest_fb_row)

        add_row = QHBoxLayout()
        add_row.setSpacing(6)
        self._custom_model_input = QLineEdit()
        self._custom_model_input.setPlaceholderText("Add custom Gemini model ID...")
        self._custom_model_track = QComboBox()
        self._custom_model_track.addItem("REST", "rest")
        self._custom_model_track.addItem("Live WS", "live")
        add_model_btn = QPushButton("Add")
        add_model_btn.setObjectName("ghostBtn")
        add_model_btn.setCursor(Qt.CursorShape.PointingHandCursor)
        add_model_btn.clicked.connect(self._add_custom_model)
        add_row.addWidget(self._custom_model_input, 1)
        add_row.addWidget(self._custom_model_track)
        add_row.addWidget(add_model_btn)
        model_l.addLayout(add_row)

        sw_lbl = QLabel("Model switching history")
        sw_lbl.setObjectName("fieldLabel")
        model_l.addWidget(sw_lbl)

        self._switch_history_list = QListWidget()
        self._switch_history_list.setFixedHeight(76)
        self._switch_history_list.setStyleSheet(
            "QListWidget { background: #F8FAFE; border: 1px solid #DCE5F4; border-radius: 8px; font-size: 11px; color: #0B1F3A; }"
        )
        self._switch_history_list.addItem("No model switches yet.")
        model_l.addWidget(self._switch_history_list)

        layout.addWidget(model_card)

        # ── Encrypted Gemini API Key card ────────────────────────────────────
        key_card = QFrame()
        key_card.setObjectName("card")
        key_l = QVBoxLayout(key_card)
        key_l.setContentsMargins(16, 14, 16, 14)
        key_l.setSpacing(8)

        key_header = QHBoxLayout()
        key_title = QLabel("Gemini API Key")
        key_title.setObjectName("sectionTitle")
        self._key_badge = QLabel("Checking...")
        self._key_badge.setFont(QFont("Segoe UI", 9, QFont.Weight.Bold))
        key_header.addWidget(key_title)
        key_header.addStretch(1)
        key_header.addWidget(self._key_badge)
        key_l.addLayout(key_header)

        self._key_preview = QLabel("")
        self._key_preview.setObjectName("muted")
        key_l.addWidget(self._key_preview)

        key_input_row = QHBoxLayout()
        key_input_row.setSpacing(6)
        self._key_input = QLineEdit()
        self._key_input.setPlaceholderText("Paste AIza... Gemini API key")
        self._key_input.setEchoMode(QLineEdit.EchoMode.Password)
        self._show_key_btn = QPushButton("Show")
        self._show_key_btn.setObjectName("ghostBtn")
        self._show_key_btn.setCheckable(True)
        self._show_key_btn.toggled.connect(self._toggle_key_visibility)
        key_input_row.addWidget(self._key_input, 1)
        key_input_row.addWidget(self._show_key_btn)
        key_l.addLayout(key_input_row)

        key_btn_row = QHBoxLayout()
        key_btn_row.setSpacing(8)
        save_key_btn = QPushButton("Save key")
        save_key_btn.setObjectName("actionBtn")
        save_key_btn.setCursor(Qt.CursorShape.PointingHandCursor)
        save_key_btn.clicked.connect(self._save_api_key)
        self._clear_key_btn = QPushButton("Clear")
        self._clear_key_btn.setObjectName("ghostBtn")
        self._clear_key_btn.setCursor(Qt.CursorShape.PointingHandCursor)
        self._clear_key_btn.clicked.connect(self._clear_api_key)
        key_btn_row.addWidget(save_key_btn)
        key_btn_row.addWidget(self._clear_key_btn)
        key_btn_row.addStretch(1)
        key_l.addLayout(key_btn_row)

        dpapi_note = QLabel("Encrypted with Windows DPAPI (bound to your Windows user account).")
        dpapi_note.setObjectName("muted")
        dpapi_note.setWordWrap(True)
        key_l.addWidget(dpapi_note)

        layout.addWidget(key_card)

        # ── Task History & Recovery card ─────────────────────────────────────
        hist_card = QFrame()
        hist_card.setObjectName("card")
        hist_l = QVBoxLayout(hist_card)
        hist_l.setContentsMargins(16, 14, 16, 14)
        hist_l.setSpacing(8)

        hist_header = QHBoxLayout()
        hist_title = QLabel("Task History")
        hist_title.setObjectName("sectionTitle")
        self._history_summary = QLabel("✓ 0  ·  ✗ 0  ·  ⏳ 0")
        self._history_summary.setObjectName("muted")
        self._history_summary.setStyleSheet(
            "color: #365075; background: #EEF3FA; border: 1px solid #D5E0F2; "
            "border-radius: 9px; padding: 3px 9px; font-size: 11px; font-weight: 700;"
        )
        hist_header.addWidget(hist_title)
        hist_header.addStretch(1)
        hist_header.addWidget(self._history_summary)
        hist_l.addLayout(hist_header)

        self._pending_bar = QFrame()
        self._pending_bar.setStyleSheet(
            "background-color: #FFFBEB; border: 1px solid #F59E0B; border-radius: 10px;"
        )
        pend_l = QVBoxLayout(self._pending_bar)
        pend_l.setContentsMargins(10, 8, 10, 8)
        pend_l.setSpacing(6)
        self._pending_label = QLabel("")
        self._pending_label.setWordWrap(True)
        self._pending_label.setStyleSheet("color: #92400E; font-size: 12px; font-weight: 700; border: none;")
        pend_l.addWidget(self._pending_label)
        pend_btns = QHBoxLayout()
        pend_btns.setSpacing(6)
        approve_btn = QPushButton("Approve")
        approve_btn.setCursor(Qt.CursorShape.PointingHandCursor)
        approve_btn.setStyleSheet(
            "background: #10B981; color: #FFFFFF; border: none; border-radius: 8px; padding: 6px 12px; font-size: 12px; font-weight: 700;"
        )
        approve_btn.clicked.connect(self._approve_pending_action)
        cancel_btn = QPushButton("Cancel")
        cancel_btn.setCursor(Qt.CursorShape.PointingHandCursor)
        cancel_btn.setStyleSheet(
            "background: #FEF2F2; color: #DC2626; border: 1px solid #FECACA; border-radius: 8px; padding: 6px 12px; font-size: 12px; font-weight: 700;"
        )
        cancel_btn.clicked.connect(self._dismiss_pending_action)
        pend_btns.addWidget(approve_btn)
        pend_btns.addWidget(cancel_btn)
        pend_btns.addStretch(1)
        pend_l.addLayout(pend_btns)
        self._pending_bar.setVisible(False)
        hist_l.addWidget(self._pending_bar)

        self._history_list = QListWidget()
        self._history_list.setFixedHeight(132)
        self._history_list.setStyleSheet(
            "QListWidget { background-color: #F8FAFE; border: 1px solid #DCE5F4; border-radius: 10px; "
            "padding: 4px; font-size: 11px; color: #0B1F3A; }"
            "QListWidget::item { padding: 4px 6px; border-radius: 6px; }"
        )
        self._history_list.addItem("Completed, failed, and pending actions will appear here with timestamps.")
        hist_l.addWidget(self._history_list)

        hist_btn_row = QHBoxLayout()
        hist_btn_row.setSpacing(6)
        self._undo_btn = QPushButton("Undo Last")
        self._undo_btn.setObjectName("ghostBtn")
        self._undo_btn.setCursor(Qt.CursorShape.PointingHandCursor)
        self._undo_btn.clicked.connect(self._undo_last_action)
        refresh_hist_btn = QPushButton("Refresh")
        refresh_hist_btn.setObjectName("ghostBtn")
        refresh_hist_btn.setCursor(Qt.CursorShape.PointingHandCursor)
        refresh_hist_btn.clicked.connect(self._refresh_history_ui)
        clear_hist_btn = QPushButton("Clear")
        clear_hist_btn.setObjectName("ghostBtn")
        clear_hist_btn.setCursor(Qt.CursorShape.PointingHandCursor)
        clear_hist_btn.clicked.connect(self._clear_task_history)
        hist_btn_row.addWidget(self._undo_btn)
        hist_btn_row.addWidget(refresh_hist_btn)
        hist_btn_row.addWidget(clear_hist_btn)
        hist_btn_row.addStretch(1)
        hist_l.addLayout(hist_btn_row)
        layout.addWidget(hist_card)

        # ── Diagnostics & Self-Test card (launcher only, not overlay) ────────
        diag_card = QFrame()
        diag_card.setObjectName("card")
        diag_l = QVBoxLayout(diag_card)
        diag_l.setContentsMargins(16, 14, 16, 14)
        diag_l.setSpacing(8)

        diag_title = QLabel("Diagnostics & Self-Test")
        diag_title.setObjectName("sectionTitle")
        diag_l.addWidget(diag_title)

        admin_txt = "Yes" if is_admin() else "No"
        self._stats_label = QLabel(f"Model: —  |  Frames: 0  |  Actions: 0  |  Admin: {admin_txt}")
        self._stats_label.setObjectName("muted")
        diag_l.addWidget(self._stats_label)

        try:
            from plugins import active_plugins_summary
            plug_txt = active_plugins_summary()
        except Exception:
            plug_txt = "SmoothDraw · VectorText · System · Files"
        plugins_lbl = QLabel(f"Plugins: {plug_txt}")
        plugins_lbl.setObjectName("muted")
        diag_l.addWidget(plugins_lbl)

        test_row = QHBoxLayout()
        test_row.setSpacing(6)
        test_mouse_btn = QPushButton("Test Mouse")
        test_mouse_btn.setObjectName("ghostBtn")
        test_mouse_btn.setCursor(Qt.CursorShape.PointingHandCursor)
        test_mouse_btn.clicked.connect(self._run_mouse_test)

        test_yt_btn = QPushButton("Test YouTube")
        test_yt_btn.setObjectName("ghostBtn")
        test_yt_btn.setCursor(Qt.CursorShape.PointingHandCursor)
        test_yt_btn.clicked.connect(self._run_youtube_test)

        open_log_btn = QPushButton("Open Log")
        open_log_btn.setObjectName("ghostBtn")
        open_log_btn.setCursor(Qt.CursorShape.PointingHandCursor)
        open_log_btn.clicked.connect(self._open_log_file)

        test_row.addWidget(test_mouse_btn)
        test_row.addWidget(test_yt_btn)
        test_row.addWidget(open_log_btn)
        diag_l.addLayout(test_row)

        self._log_box = QPlainTextEdit()
        self._log_box.setReadOnly(True)
        self._log_box.setMaximumBlockCount(150)
        self._log_box.setFixedHeight(110)
        self._log_box.setPlaceholderText("Live tool calls, screen frames, and errors appear here...")
        self._log_box.setStyleSheet(
            "background-color: #0B192E; color: #CFE2FF; border: 1px solid #1E3A5F; "
            "border-radius: 9px; padding: 6px; font-family: Consolas, monospace; font-size: 10px;"
        )
        diag_l.addWidget(self._log_box)
        layout.addWidget(diag_card)

        # ── Footer ───────────────────────────────────────────────────────────
        footer = QLabel("Powered by Gemini 4 Live · Fast Synchronous Control")
        footer.setObjectName("footer")
        footer.setAlignment(Qt.AlignmentFlag.AlignCenter)
        layout.addWidget(footer)
        layout.addStretch(1)

        scroll.setWidget(body)
        root_layout.addWidget(scroll)
        self.setCentralWidget(root)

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

            self._hero_model_pill.setText(f"Active Model: {live_active}  ·  Vision: {rest_active}")
            self._active_live_lbl.setText(f"Active Model: {live_active}\nReason: {live_reason}")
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
                item = QListWidgetItem(f"Fallback {idx}: {MODEL_MANAGER.display_name(mid)} [{MODEL_MANAGER.status_label(mid)}]")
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
                item = QListWidgetItem(f"Fallback {idx}: {MODEL_MANAGER.display_name(mid)} [{MODEL_MANAGER.status_label(mid)}]")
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
            return
        self._model_check_btn.setEnabled(False)
        self._model_check_btn.setText("Checking...")

        import threading

        def _probe() -> None:
            ok, msg, _ = MODEL_MANAGER.check_availability(api_key)
            self._model_check_done.emit(ok, msg)

        threading.Thread(target=_probe, daemon=True).start()

    def _on_model_check_done(self, ok: bool, message: str) -> None:
        self._model_check_btn.setEnabled(True)
        self._model_check_btn.setText("Check Models")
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

    def _toggle_key_visibility(self, checked: bool) -> None:
        self._key_input.setEchoMode(QLineEdit.EchoMode.Normal if checked else QLineEdit.EchoMode.Password)
        self._show_key_btn.setText("Hide" if checked else "Show")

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
        custom = get_custom_api_key()
        default = get_default_api_key()
        if custom:
            self._key_badge.setText("Custom key")
            self._key_badge.setStyleSheet(
                "color: #047857; background: #ECFDF5; border: 1px solid #A7F3D0; "
                "border-radius: 9px; padding: 3px 9px;"
            )
            self._key_preview.setText(f"Active key: {masked_preview(custom)}")
            self._clear_key_btn.setText("Use built-in" if default else "Clear")
            self._clear_key_btn.setEnabled(True)
        elif default:
            self._key_badge.setText("Built-in key")
            self._key_badge.setStyleSheet(
                "color: #005AE0; background: #EFF6FF; border: 1px solid #BFDBFE; "
                "border-radius: 9px; padding: 3px 9px;"
            )
            self._key_preview.setText(f"Active key: {masked_preview(default)}")
            self._clear_key_btn.setText("Clear")
            self._clear_key_btn.setEnabled(False)
        else:
            self._key_badge.setText("Missing")
            self._key_badge.setStyleSheet(
                "color: #B91C1C; background: #FEF2F2; border: 1px solid #FECACA; "
                "border-radius: 9px; padding: 3px 9px;"
            )
            self._key_preview.setText("Add your Gemini API key to start Glider.")
            self._clear_key_btn.setText("Clear")
            self._clear_key_btn.setEnabled(False)

    def _show_error(self, message: str) -> None:
        self._error_banner.setText(message)
        self._error_banner.setVisible(True)

    def _clear_error(self) -> None:
        self._error_banner.setText("")
        self._error_banner.setVisible(False)

    def _set_running_ui(self, running: bool) -> None:
        if running:
            self._status_pill.setText("● Active")
            self._status_pill.setStyleSheet(
                "color: #FFFFFF; background: #10B981; border-radius: 13px; padding: 0 12px;"
            )
            self._toggle_btn.setText("Stop Glider")
            self._toggle_btn.setObjectName("primaryStop")
            self._cmd_card.setVisible(True)
        else:
            self._status_pill.setText("● Ready")
            self._status_pill.setStyleSheet(
                "color: #D7E8FF; background: rgba(255,255,255,0.16); border-radius: 13px; padding: 0 12px;"
            )
            self._toggle_btn.setText("Start Glider")
            self._toggle_btn.setObjectName("primaryStart")
            self._cmd_card.setVisible(False)
        # Re-polish button so QSS switches cleanly between #primaryStart and #primaryStop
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
            self._show_error("Gemini API key is missing. Add one in the API Key card below.")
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
        self._history_entries = list(entries)
        done_n = sum(1 for e in entries if e.get("status") == "completed")
        fail_n = sum(1 for e in entries if e.get("status") == "failed")
        pend_n = sum(1 for e in entries if e.get("status") == "pending")
        self._history_summary.setText(f"✓ {done_n}  ·  ✗ {fail_n}  ·  ⏳ {pend_n}")

        actions_ref = self._agent.actions if self._agent is not None else self._last_actions
        undo_n = actions_ref.undo_stack_count() if actions_ref is not None else 0
        self._undo_btn.setText(f"Undo Last ({undo_n})" if undo_n > 0 else "Undo Last")

        pending_item = next((e for e in reversed(entries) if e.get("status") == "pending"), None)
        if pending_item is not None and self._agent is not None:
            self._pending_entry_id = int(pending_item.get("id", -1))
            desc = pending_item.get("detail") or pending_item.get("tool", "")
            self._pending_label.setText(f"Pending confirmation [{pending_item.get('t', '')}]: {desc}")
            self._pending_bar.setVisible(True)
        else:
            self._pending_entry_id = None
            self._pending_bar.setVisible(False)

        self._history_list.clear()
        if not entries:
            item = QListWidgetItem("Completed, failed, and pending actions will appear here with timestamps.")
            item.setForeground(QColor("#5C6F8C"))
            self._history_list.addItem(item)
            return

        color_map = {
            "completed": QColor("#047857"),
            "failed": QColor("#DC2626"),
            "pending": QColor("#B45309"),
            "cancelled": QColor("#64748B"),
        }
        badge_map = {
            "completed": "DONE",
            "failed": "FAIL",
            "pending": "PENDING",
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
            item.setForeground(color_map.get(status, QColor("#0B1F3A")))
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
        if self._agent and self._agent.is_running:
            self._agent.send_text(text)
            self._cmd_input.clear()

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
    app.setStyleSheet(APP_QSS)

    win = GliderMainWindow()
    win.show()
    return app.exec()


if __name__ == "__main__":
    raise SystemExit(main())
