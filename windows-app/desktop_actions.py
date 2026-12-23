"""
Native Windows desktop automation engine for Glider Desktop.

Key fixes for reliability inside PyInstaller --windowed builds on Windows 10/11:
- Calls SetProcessDpiAwarenessContext(PER_MONITOR_AWARE_V2) so Qt, mss, and
  Win32 input share the exact same physical pixel coordinate space on 125%/150%
  scaled laptops.
- Uses native Win32 SetCursorPos + SendInput directly (checking return codes so
  Windows UIPI / Admin blocks are explicitly detected and reported instead of
  failing silently, and avoiding PyAutoGUI's 4-corner FailSafeException trap).
- Uses native Win32 EnumWindows / GetForegroundWindow / SetForegroundWindow.
- Initializes COM (CoInitialize) on worker threads before ShellExecuteW / startfile.
- Uses a multi-step fallback chain for open_url and open_app so YouTube and
  installed apps always launch reliably.
- Captures RAM-only 960px JPEG frames via mss with PIL.ImageGrab fallback
  (zero disk retention).
"""

from __future__ import annotations

import ctypes
import ctypes.wintypes
import io
import logging
import os
import shutil
import subprocess
import sys
import time
import webbrowser
from pathlib import Path
from typing import Callable, List, Optional, Tuple

import pyperclip
from PIL import Image, ImageGrab

from shape_math import Stroke, generate_strokes, has_built_in

try:
    import mss
except Exception:
    mss = None  # type: ignore

if sys.platform != "win32":
    try:
        import pyautogui  # type: ignore
        pyautogui.FAILSAFE = False
        pyautogui.PAUSE = 0.01
    except Exception:
        pyautogui = None  # type: ignore
else:
    pyautogui = None  # type: ignore

logger = logging.getLogger("glider.desktop")

IS_WINDOWS = sys.platform == "win32"

# ── Windows constants ────────────────────────────────────────────────────────
INPUT_MOUSE = 0
INPUT_KEYBOARD = 1

MOUSEEVENTF_MOVE = 0x0001
MOUSEEVENTF_LEFTDOWN = 0x0002
MOUSEEVENTF_LEFTUP = 0x0004
MOUSEEVENTF_RIGHTDOWN = 0x0008
MOUSEEVENTF_RIGHTUP = 0x0010
MOUSEEVENTF_MIDDLEDOWN = 0x0020
MOUSEEVENTF_MIDDLEUP = 0x0040
MOUSEEVENTF_WHEEL = 0x0800
MOUSEEVENTF_HWHEEL = 0x01000
MOUSEEVENTF_ABSOLUTE = 0x8000

KEYEVENTF_EXTENDEDKEY = 0x0001
KEYEVENTF_KEYUP = 0x0002
KEYEVENTF_UNICODE = 0x0004

SW_RESTORE = 9
SW_SHOWNORMAL = 1

DETACHED_PROCESS = 0x00000008
CREATE_NEW_PROCESS_GROUP = 0x00000200
CREATE_NO_WINDOW = 0x08000000

SM_CXSCREEN = 0
SM_CYSCREEN = 1

VK_MAP = {
    "backspace": 0x08, "bs": 0x08,
    "tab": 0x09,
    "enter": 0x0D, "return": 0x0D,
    "shift": 0x10, "ctrl": 0x11, "control": 0x11, "alt": 0x12,
    "pause": 0x13, "capslock": 0x14,
    "esc": 0x1B, "escape": 0x1B,
    "space": 0x20, "pageup": 0x21, "pgup": 0x21, "pagedown": 0x22, "pgdn": 0x22,
    "end": 0x23, "home": 0x24,
    "left": 0x25, "up": 0x26, "right": 0x27, "down": 0x28,
    "printscreen": 0x2C, "insert": 0x2D, "delete": 0x2E, "del": 0x2E,
    "win": 0x5B, "windows": 0x5B, "super": 0x5B, "lwin": 0x5B,
    "f1": 0x70, "f2": 0x71, "f3": 0x72, "f4": 0x73, "f5": 0x74, "f6": 0x75,
    "f7": 0x76, "f8": 0x77, "f9": 0x78, "f10": 0x79, "f11": 0x7A, "f12": 0x7B,
    "plus": 0xBB, "=": 0xBB, "-": 0xBD, "minus": 0xBD, ",": 0xBC, ".": 0xBE, "/": 0xBF,
}

EXTENDED_VKS = {0x21, 0x22, 0x23, 0x24, 0x25, 0x26, 0x27, 0x28, 0x2C, 0x2D, 0x2E, 0x5B}

# Exact ctypes Win32 INPUT union (sizeof == 40 on 64-bit Windows)
ULONG_PTR = ctypes.c_size_t


class _MOUSEINPUT(ctypes.Structure):
    _fields_ = [
        ("dx", ctypes.wintypes.LONG),
        ("dy", ctypes.wintypes.LONG),
        ("mouseData", ctypes.wintypes.DWORD),
        ("dwFlags", ctypes.wintypes.DWORD),
        ("time", ctypes.wintypes.DWORD),
        ("dwExtraInfo", ULONG_PTR),
    ]


class _KEYBDINPUT(ctypes.Structure):
    _fields_ = [
        ("wVk", ctypes.wintypes.WORD),
        ("wScan", ctypes.wintypes.WORD),
        ("dwFlags", ctypes.wintypes.DWORD),
        ("time", ctypes.wintypes.DWORD),
        ("dwExtraInfo", ULONG_PTR),
    ]


class _HARDWAREINPUT(ctypes.Structure):
    _fields_ = [
        ("uMsg", ctypes.wintypes.DWORD),
        ("wParamL", ctypes.wintypes.WORD),
        ("wParamH", ctypes.wintypes.WORD),
    ]


class _INPUT_UNION(ctypes.Union):
    _fields_ = [("mi", _MOUSEINPUT), ("ki", _KEYBDINPUT), ("hi", _HARDWAREINPUT)]


class _INPUT(ctypes.Structure):
    _fields_ = [("type", ctypes.wintypes.DWORD), ("u", _INPUT_UNION)]


def enable_dpi_awareness() -> None:
    """Enables Per-Monitor DPI Awareness v2 on Windows BEFORE creating Qt/GUI."""
    if not IS_WINDOWS:
        return
    try:
        # DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2 = (DPI_AWARENESS_CONTEXT)-4
        ctypes.windll.user32.SetProcessDpiAwarenessContext(ctypes.c_void_p(-4))
        return
    except Exception:
        pass
    try:
        ctypes.windll.shcore.SetProcessDpiAwareness(2)
        return
    except Exception:
        pass
    try:
        ctypes.windll.user32.SetProcessDPIAware()
    except Exception:
        pass


def is_admin() -> bool:
    if not IS_WINDOWS:
        return False
    try:
        return bool(ctypes.windll.shell32.IsUserAnAdmin())
    except Exception:
        return False


def _ensure_com() -> None:
    """Initializes COM on the current worker thread so Shell verbs & links work."""
    if not IS_WINDOWS:
        return
    try:
        ctypes.windll.ole32.CoInitialize(None)
    except Exception:
        pass


def _shell_open(target: str) -> int:
    """Calls Win32 ShellExecuteW with proper 64-bit restype/argtypes and returns integer status (>32 = success)."""
    if not IS_WINDOWS:
        return 0
    fn = ctypes.windll.shell32.ShellExecuteW
    fn.argtypes = [
        ctypes.wintypes.HWND,
        ctypes.wintypes.LPCWSTR,
        ctypes.wintypes.LPCWSTR,
        ctypes.wintypes.LPCWSTR,
        ctypes.wintypes.LPCWSTR,
        ctypes.c_int,
    ]
    fn.restype = ctypes.c_size_t
    return int(fn(None, "open", target, None, None, SW_SHOWNORMAL) or 0)


def _vk_from_name(name: str) -> int:
    k = name.strip().lower()
    if k in VK_MAP:
        return VK_MAP[k]
    if len(k) == 1:
        ch = k.upper()
        if "A" <= ch <= "Z" or "0" <= ch <= "9":
            return ord(ch)
        if IS_WINDOWS:
            res = ctypes.windll.user32.VkKeyScanW(ord(k))
            if res != -1:
                return res & 0xFF
    return 0


def _send_input(inputs: List[_INPUT]) -> int:
    if not IS_WINDOWS or not inputs:
        return 0
    arr = (_INPUT * len(inputs))(*inputs)
    user32 = ctypes.windll.user32
    sent = user32.SendInput(len(inputs), arr, ctypes.sizeof(_INPUT))
    return int(sent)


def _key_event(vk: int, keyup: bool = False) -> _INPUT:
    flags = KEYEVENTF_KEYUP if keyup else 0
    if vk in EXTENDED_VKS:
        flags |= KEYEVENTF_EXTENDEDKEY
    inp = _INPUT()
    inp.type = INPUT_KEYBOARD
    inp.u.ki = _KEYBDINPUT(wVk=vk, wScan=0, dwFlags=flags, time=0, dwExtraInfo=0)
    return inp


def _mouse_event_input(flags: int, mouse_data: int = 0) -> _INPUT:
    inp = _INPUT()
    inp.type = INPUT_MOUSE
    inp.u.mi = _MOUSEINPUT(dx=0, dy=0, mouseData=mouse_data & 0xFFFFFFFF, dwFlags=flags, time=0, dwExtraInfo=0)
    return inp


def is_kill_hotkey_pressed() -> bool:
    """Checks Ctrl+Shift+X globally on Windows without blocking any app."""
    if not IS_WINDOWS:
        return False
    try:
        gaks = ctypes.windll.user32.GetAsyncKeyState
        return bool((gaks(0x11) & 0x8000) and (gaks(0x10) & 0x8000) and (gaks(0x58) & 0x8000))
    except Exception:
        return False


class _EdgeHotkey:
    """Detects a clean rising-edge global hotkey press without repeating while held."""

    def __init__(self, vks: Tuple[int, ...]) -> None:
        self._vks = vks
        self._was_down = False

    def poll(self) -> bool:
        if not IS_WINDOWS:
            return False
        try:
            gaks = ctypes.windll.user32.GetAsyncKeyState
            down = all(bool(gaks(vk) & 0x8000) for vk in self._vks)
        except Exception:
            return False
        fired = down and not self._was_down
        self._was_down = down
        return fired


class DoubleEscDetector:
    """Skydive-style hard stop: press Esc twice within 0.65 s."""

    def __init__(self, window_s: float = 0.65) -> None:
        self._window_s = window_s
        self._edge = _EdgeHotkey((0x1B,))
        self._last_tap = 0.0

    def poll(self) -> bool:
        if not self._edge.poll():
            return False
        now = time.monotonic()
        if now - self._last_tap <= self._window_s:
            self._last_tap = 0.0
            return True
        self._last_tap = now
        return False


_MUTE_HOTKEY = _EdgeHotkey((0x11, 0x12, 0x4D))   # Ctrl+Alt+M
_FOCUS_HOTKEY = _EdgeHotkey((0x11, 0x12, 0x20))  # Ctrl+Alt+Space


def is_mute_hotkey_pressed() -> bool:
    return _MUTE_HOTKEY.poll()


def is_focus_hotkey_pressed() -> bool:
    return _FOCUS_HOTKEY.poll()


def compute_frame_diff(img_a: Image.Image, img_b: Image.Image) -> float:
    """Fast RAM-only mean absolute pixel difference (0..255) on a 120x68 grayscale thumbnail."""
    try:
        ta = list(img_a.resize((120, 68), Image.Resampling.BILINEAR).convert("L").getdata())
        tb = list(img_b.resize((120, 68), Image.Resampling.BILINEAR).convert("L").getdata())
        if not ta or len(ta) != len(tb):
            return 0.0
        return sum(abs(a - b) for a, b in zip(ta, tb)) / float(len(ta))
    except Exception:
        return 0.0


def _find_browser_exe() -> Optional[str]:
    if not IS_WINDOWS:
        return shutil.which("google-chrome") or shutil.which("chromium") or shutil.which("firefox")
    candidates = [
        r"C:\Program Files\Google\Chrome\Application\chrome.exe",
        r"C:\Program Files (x86)\Google\Chrome\Application\chrome.exe",
        os.path.expandvars(r"%LOCALAPPDATA%\Google\Chrome\Application\chrome.exe"),
        r"C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe",
        r"C:\Program Files\Microsoft\Edge\Application\msedge.exe",
        r"C:\Program Files\BraveSoftware\Brave-Browser\Application\brave.exe",
        r"C:\Program Files\Mozilla Firefox\firefox.exe",
    ]
    for p in candidates:
        if p and Path(p).exists():
            return p
    for name in ("chrome.exe", "msedge.exe", "brave.exe", "firefox.exe"):
        found = shutil.which(name)
        if found:
            return found
    return None


def _lookup_app_path_registry(exe_name: str) -> Optional[str]:
    if not IS_WINDOWS:
        return None
    try:
        import winreg  # type: ignore
    except Exception:
        return None
    names = [exe_name] if exe_name.lower().endswith(".exe") else [f"{exe_name}.exe", exe_name]
    for root in (winreg.HKEY_CURRENT_USER, winreg.HKEY_LOCAL_MACHINE):
        for n in names:
            sub = rf"SOFTWARE\Microsoft\Windows\CurrentVersion\App Paths\{n}"
            try:
                with winreg.OpenKey(root, sub) as key:
                    val, _ = winreg.QueryValueEx(key, None)
                    if val and Path(str(val).strip('"')).exists():
                        return str(val).strip('"')
            except Exception:
                continue
    return None


WINDOWS_APP_ALIASES = {
    "chrome": ["chrome.exe", r"C:\Program Files\Google\Chrome\Application\chrome.exe", r"C:\Program Files (x86)\Google\Chrome\Application\chrome.exe"],
    "google chrome": ["chrome.exe", r"C:\Program Files\Google\Chrome\Application\chrome.exe"],
    "edge": ["msedge.exe"],
    "microsoft edge": ["msedge.exe"],
    "browser": ["chrome.exe", "msedge.exe"],
    "notepad": ["notepad.exe"],
    "paint": ["mspaint.exe"],
    "ms paint": ["mspaint.exe"],
    "calculator": ["calc.exe"],
    "calc": ["calc.exe"],
    "explorer": ["explorer.exe"],
    "file explorer": ["explorer.exe"],
    "files": ["explorer.exe"],
    "cmd": ["cmd.exe"],
    "command prompt": ["cmd.exe"],
    "terminal": ["wt.exe", "powershell.exe"],
    "powershell": ["powershell.exe"],
    "task manager": ["taskmgr.exe"],
    "control panel": ["control.exe"],
    "vscode": ["code", "code.cmd"],
    "vs code": ["code", "code.cmd"],
    "settings": ["ms-settings:"],
    "installed apps": ["ms-settings:appsfeatures"],
    "apps": ["ms-settings:appsfeatures"],
    "uninstall": ["ms-settings:appsfeatures"],
    "microsoft store": ["ms-windows-store:"],
    "store": ["ms-windows-store:"],
    "camera": ["microsoft.windows.camera:"],
    "photos": ["ms-photos:"],
    "clock": ["ms-clock:"],
    "mail": ["outlookmail:"],
    "spotify": ["spotify:", "spotify.exe"],
    "whatsapp": ["whatsapp:", "WhatsApp.exe"],
    "telegram": ["tg:", "Telegram.exe"],
    "discord": ["discord:", "Discord.exe"],
    "youtube": ["https://www.youtube.com"],
}


class DesktopActions:
    def __init__(self, speed_mode: str = "balanced") -> None:
        self.speed_mode = speed_mode
        self.screen_w, self.screen_h = self._query_screen_size()
        self.last_input_blocked = False
        self._last_bot_pos: Optional[Tuple[int, int]] = None
        self._last_bot_time: float = 0.0

    def user_moved_mouse(self, threshold_px: int = 42, recent_window_s: float = 3.0) -> bool:
        """Returns True if the human user moved the physical mouse away from Glider's last position."""
        if self._last_bot_pos is None:
            return False
        if (time.monotonic() - self._last_bot_time) > recent_window_s:
            return False
        cx, cy = self._get_cursor_pos()
        bx, by = self._last_bot_pos
        return (abs(cx - bx) > threshold_px) or (abs(cy - by) > threshold_px)

    def _query_screen_size(self) -> Tuple[int, int]:
        if IS_WINDOWS:
            try:
                user32 = ctypes.windll.user32
                w = int(user32.GetSystemMetrics(SM_CXSCREEN))
                h = int(user32.GetSystemMetrics(SM_CYSCREEN))
                if w > 0 and h > 0:
                    return w, h
            except Exception:
                pass
        if pyautogui is not None:
            try:
                w, h = pyautogui.size()
                return int(w), int(h)
            except Exception:
                pass
        return 1920, 1080

    def set_speed_mode(self, mode: str) -> None:
        self.speed_mode = (mode or "balanced").lower()

    def move_duration_s(self) -> float:
        return {"fast": 0.06, "deliberate": 0.36}.get(self.speed_mode, 0.18)

    def settle_s(self) -> float:
        return {"fast": 0.25, "deliberate": 0.85}.get(self.speed_mode, 0.48)

    def norm_to_px(self, nx: float, ny: float) -> Tuple[int, int]:
        cx = max(0.0, min(1000.0, float(nx))) / 1000.0 * max(1, self.screen_w - 1)
        cy = max(0.0, min(1000.0, float(ny))) / 1000.0 * max(1, self.screen_h - 1)
        return int(cx), int(cy)

    def _get_cursor_pos(self) -> Tuple[int, int]:
        if IS_WINDOWS:
            pt = ctypes.wintypes.POINT()
            if ctypes.windll.user32.GetCursorPos(ctypes.byref(pt)):
                return int(pt.x), int(pt.y)
        if pyautogui is not None:
            try:
                x, y = pyautogui.position()
                return int(x), int(y)
            except Exception:
                pass
        return self.screen_w // 2, self.screen_h // 2

    def _set_cursor_pos(self, px: int, py: int) -> bool:
        ix = max(0, min(self.screen_w - 1, int(px)))
        iy = max(0, min(self.screen_h - 1, int(py)))
        self._last_bot_pos = (ix, iy)
        self._last_bot_time = time.monotonic()
        if IS_WINDOWS:
            ok = bool(ctypes.windll.user32.SetCursorPos(ix, iy))
            if not ok:
                # Fallback via SendInput absolute coordinates
                ax = int(ix * 65535 / max(1, self.screen_w - 1))
                ay = int(iy * 65535 / max(1, self.screen_h - 1))
                inp = _INPUT()
                inp.type = INPUT_MOUSE
                inp.u.mi = _MOUSEINPUT(dx=ax, dy=ay, mouseData=0, dwFlags=MOUSEEVENTF_MOVE | MOUSEEVENTF_ABSOLUTE, time=0, dwExtraInfo=0)
                sent = _send_input([inp])
                if sent == 0:
                    self.last_input_blocked = True
                    return False
            self.last_input_blocked = False
            return True
        if pyautogui is not None:
            pyautogui.moveTo(ix, iy, duration=0.0)
            return True
        return False

    def _smooth_move_px(self, px: int, py: int, duration_s: float) -> bool:
        sx, sy = self._get_cursor_pos()
        steps = max(1, min(30, int(duration_s / 0.012)))
        if duration_s <= 0.01 or steps <= 1:
            return self._set_cursor_pos(px, py)
        ok = True
        for i in range(1, steps + 1):
            t = i / float(steps)
            # easeOutQuad
            eased = 1.0 - (1.0 - t) * (1.0 - t)
            cx = int(sx + (px - sx) * eased)
            cy = int(sy + (py - sy) * eased)
            ok = self._set_cursor_pos(cx, cy) and ok
            time.sleep(duration_s / steps)
        return ok

    def _mouse_button(self, button: str, down: bool) -> int:
        btn = button.lower()
        if btn == "right":
            flag = MOUSEEVENTF_RIGHTDOWN if down else MOUSEEVENTF_RIGHTUP
        elif btn == "middle":
            flag = MOUSEEVENTF_MIDDLEDOWN if down else MOUSEEVENTF_MIDDLEUP
        else:
            flag = MOUSEEVENTF_LEFTDOWN if down else MOUSEEVENTF_LEFTUP
        if IS_WINDOWS:
            sent = _send_input([_mouse_event_input(flag)])
            if sent == 0:
                self.last_input_blocked = True
            return sent
        if pyautogui is not None:
            if down:
                pyautogui.mouseDown(button=btn)
            else:
                pyautogui.mouseUp(button=btn)
            return 1
        return 0

    def capture_image(self) -> Image.Image:
        """Captures the primary monitor at full native physical resolution strictly in RAM."""
        img: Optional[Image.Image] = None
        last_err: Optional[Exception] = None

        if mss is not None:
            try:
                with mss.mss() as sct:
                    monitor = sct.monitors[1] if len(sct.monitors) > 1 else sct.monitors[0]
                    self.screen_w = int(monitor["width"])
                    self.screen_h = int(monitor["height"])
                    raw = sct.grab(monitor)
                    img = Image.frombytes("RGB", raw.size, raw.bgra, "raw", "BGRX")
            except Exception as exc:
                last_err = exc

        if img is None:
            try:
                grabbed = ImageGrab.grab(all_screens=False)
                img = grabbed.convert("RGB")
                self.screen_w, self.screen_h = img.size
            except Exception as exc:
                raise RuntimeError(f"screen_capture_failed: mss={last_err}; ImageGrab={exc}") from exc

        return img

    def capture_jpeg(self, target_width: int = 0, quality: int = 86) -> bytes:
        """
        Captures the primary monitor strictly in RAM (zero disk retention).
        target_width <= 0 (or >= screen_w) sends full native resolution with zero downscaling.
        Uses LANCZOS resampling and 4:4:4 chroma subsampling for crisp small UI icons & text.
        """
        img = self.capture_image()
        if target_width > 0 and img.width > target_width:
            ratio = target_width / float(img.width)
            new_h = max(1, int(img.height * ratio))
            img = img.resize((target_width, new_h), Image.Resampling.LANCZOS)
        buf = io.BytesIO()
        subsampling = 0 if quality >= 82 else 2
        img.save(buf, format="JPEG", quality=int(max(40, min(95, quality))), subsampling=subsampling, optimize=False)
        return buf.getvalue()

    def get_active_window_title(self) -> str:
        if IS_WINDOWS:
            try:
                user32 = ctypes.windll.user32
                hwnd = user32.GetForegroundWindow()
                if not hwnd:
                    return ""
                length = user32.GetWindowTextLengthW(hwnd)
                if length <= 0:
                    return ""
                buf = ctypes.create_unicode_buffer(length + 1)
                user32.GetWindowTextW(hwnd, buf, length + 1)
                return buf.value.strip()
            except Exception:
                return ""
        return ""

    def list_windows(self, limit: int = 20) -> List[str]:
        if not IS_WINDOWS:
            return []
        titles: List[str] = []
        user32 = ctypes.windll.user32

        WNDENUMPROC = ctypes.WINFUNCTYPE(ctypes.wintypes.BOOL, ctypes.wintypes.HWND, ctypes.wintypes.LPARAM)

        def _enum_cb(hwnd, _lparam):
            if not user32.IsWindowVisible(hwnd):
                return True
            length = user32.GetWindowTextLengthW(hwnd)
            if length <= 0:
                return True
            buf = ctypes.create_unicode_buffer(length + 1)
            user32.GetWindowTextW(hwnd, buf, length + 1)
            title = buf.value.strip()
            if title and title not in ("Glider Desktop", "Program Manager") and title not in titles:
                titles.append(title[:80])
            return len(titles) < limit

        try:
            user32.EnumWindows(WNDENUMPROC(_enum_cb), 0)
        except Exception:
            pass
        return titles

    def focus_window(self, query: str) -> str:
        if not IS_WINDOWS:
            return "not_windows"
        needle = query.strip().lower()
        if not needle:
            return "empty_query"
        user32 = ctypes.windll.user32
        found_hwnd: List[Tuple[int, str]] = []

        WNDENUMPROC = ctypes.WINFUNCTYPE(ctypes.wintypes.BOOL, ctypes.wintypes.HWND, ctypes.wintypes.LPARAM)

        def _enum_cb(hwnd, _lparam):
            if not user32.IsWindowVisible(hwnd):
                return True
            length = user32.GetWindowTextLengthW(hwnd)
            if length <= 0:
                return True
            buf = ctypes.create_unicode_buffer(length + 1)
            user32.GetWindowTextW(hwnd, buf, length + 1)
            title = buf.value.strip()
            if needle in title.lower():
                found_hwnd.append((hwnd, title))
                return False
            return True

        try:
            user32.EnumWindows(WNDENUMPROC(_enum_cb), 0)
            if not found_hwnd:
                return "not_found"
            hwnd, title = found_hwnd[0]
            if user32.IsIconic(hwnd):
                user32.ShowWindow(hwnd, SW_RESTORE)
            # Tap Alt briefly so Windows relaxes foreground lock
            _send_input([_key_event(0x12, False), _key_event(0x12, True)])
            user32.SetForegroundWindow(hwnd)
            return f"focused:{title[:60]}"
        except Exception as exc:
            return f"error:{exc}"

    def _uipi_hint(self) -> str:
        if not is_admin():
            return "Windows blocked input (SendInput returned 0). Target window may require Admin — try right-clicking Glider.exe -> Run as administrator."
        return "Windows blocked input (SendInput returned 0)."

    def click_px(self, px: int, py: int, button: str = "left", double_click: bool = False) -> Tuple[int, int]:
        ix = max(0, min(self.screen_w - 1, int(px)))
        iy = max(0, min(self.screen_h - 1, int(py)))
        moved = self._smooth_move_px(ix, iy, self.move_duration_s())
        if not moved:
            raise RuntimeError(self._uipi_hint())
        time.sleep(0.025)
        if IS_WINDOWS:
            s1 = self._mouse_button(button, True)
            time.sleep(0.03)
            s2 = self._mouse_button(button, False)
            if s1 == 0 or s2 == 0:
                raise RuntimeError(self._uipi_hint())
            if double_click:
                time.sleep(0.06)
                self._mouse_button(button, True)
                time.sleep(0.02)
                self._mouse_button(button, False)
        elif pyautogui is not None:
            btn = button if button in ("left", "right", "middle") else "left"
            if double_click:
                pyautogui.doubleClick(ix, iy, button=btn)
            else:
                pyautogui.click(ix, iy, button=btn)
        return ix, iy

    def click(self, nx: float, ny: float, button: str = "left") -> Tuple[int, int]:
        px, py = self.norm_to_px(nx, ny)
        return self.click_px(px, py, button=button, double_click=False)

    def double_click(self, nx: float, ny: float) -> Tuple[int, int]:
        px, py = self.click(nx, ny, "left")
        time.sleep(0.06)
        self._mouse_button("left", True)
        time.sleep(0.02)
        self._mouse_button("left", False)
        return px, py

    def move_mouse(self, nx: float, ny: float) -> Tuple[int, int]:
        px, py = self.norm_to_px(nx, ny)
        if not self._smooth_move_px(px, py, self.move_duration_s()):
            raise RuntimeError(self._uipi_hint())
        return px, py

    def drag(self, nx1: float, ny1: float, nx2: float, ny2: float, duration_ms: float = 420) -> Tuple[int, int]:
        x1, y1 = self.norm_to_px(nx1, ny1)
        x2, y2 = self.norm_to_px(nx2, ny2)
        dur = max(0.12, min(3.0, float(duration_ms) / 1000.0))
        if not self._smooth_move_px(x1, y1, min(0.2, self.move_duration_s())):
            raise RuntimeError(self._uipi_hint())
        if self._mouse_button("left", True) == 0:
            raise RuntimeError(self._uipi_hint())
        try:
            self._smooth_move_px(x2, y2, dur)
        finally:
            self._mouse_button("left", False)
        return x2, y2

    def scroll(self, direction: str, amount: int = 5) -> str:
        d = (direction or "down").strip().lower()
        delta = max(1, min(20, int(amount))) * 120
        if IS_WINDOWS:
            if d == "up":
                sent = _send_input([_mouse_event_input(MOUSEEVENTF_WHEEL, delta)])
            elif d == "left":
                sent = _send_input([_mouse_event_input(MOUSEEVENTF_HWHEEL, -delta)])
            elif d == "right":
                sent = _send_input([_mouse_event_input(MOUSEEVENTF_HWHEEL, delta)])
            else:
                sent = _send_input([_mouse_event_input(MOUSEEVENTF_WHEEL, -delta)])
            if sent == 0:
                raise RuntimeError(self._uipi_hint())
            return d
        if pyautogui is not None:
            pyautogui.scroll(delta if d == "up" else -delta)
        return d

    def hotkey(self, keys: List[str]) -> str:
        cleaned = [str(k).strip().lower() for k in keys if str(k).strip()]
        if not cleaned:
            return "empty_keys"
        if IS_WINDOWS:
            vks = [_vk_from_name(k) for k in cleaned]
            if not all(vks):
                missing = [k for k, v in zip(cleaned, vks) if not v]
                raise RuntimeError(f"unknown_key:{missing}")
            seq = [_key_event(v, False) for v in vks] + [_key_event(v, True) for v in reversed(vks)]
            sent = _send_input(seq)
            if sent == 0:
                raise RuntimeError(self._uipi_hint())
            return "+".join(cleaned)
        if pyautogui is not None:
            if len(cleaned) == 1:
                pyautogui.press(cleaned[0])
            else:
                pyautogui.hotkey(*cleaned)
        return "+".join(cleaned)

    def type_text(self, text: str, press_enter: bool = False) -> str:
        if not text:
            return "empty_text"
        if IS_WINDOWS:
            # First try native clipboard paste (fastest & 100% Hindi/Unicode safe)
            try:
                pyperclip.copy(text)
                time.sleep(0.05)
                self.hotkey(["ctrl", "v"])
                time.sleep(0.05)
            except Exception:
                # Fallback: native KEYEVENTF_UNICODE SendInput
                inps: List[_INPUT] = []
                for ch in text:
                    code = ord(ch)
                    d_inp = _INPUT()
                    d_inp.type = INPUT_KEYBOARD
                    d_inp.u.ki = _KEYBDINPUT(wVk=0, wScan=code, dwFlags=KEYEVENTF_UNICODE, time=0, dwExtraInfo=0)
                    u_inp = _INPUT()
                    u_inp.type = INPUT_KEYBOARD
                    u_inp.u.ki = _KEYBDINPUT(wVk=0, wScan=code, dwFlags=KEYEVENTF_UNICODE | KEYEVENTF_KEYUP, time=0, dwExtraInfo=0)
                    inps.extend((d_inp, u_inp))
                if _send_input(inps) == 0:
                    raise RuntimeError(self._uipi_hint())
            if press_enter:
                time.sleep(0.04)
                self.hotkey(["enter"])
            return "typed_and_entered" if press_enter else "typed"
        if pyautogui is not None:
            pyautogui.write(text, interval=0.01)
            if press_enter:
                pyautogui.press("enter")
        return "typed_and_entered" if press_enter else "typed"

    def open_url(self, raw_url: str) -> str:
        """Reliably opens a URL on Windows using multiple native launch strategies."""
        _ensure_com()
        url = (raw_url or "").strip()
        if not url:
            return "error:invalid_url"
        if "://" not in url:
            url = "https://" + url

        errors: List[str] = []
        if IS_WINDOWS:
            # 1. Explicit Win32 ShellExecuteW (works cleanly inside --windowed EXEs)
            try:
                rc = _shell_open(url)
                if rc > 32:
                    return f"opened:shell_execute:{url[:60]}"
                errors.append(f"ShellExecuteW={rc}")
            except Exception as exc:
                errors.append(f"ShellExecuteW:{exc}")

            # 2. Direct browser executable launch
            browser = _find_browser_exe()
            if browser:
                try:
                    subprocess.Popen(
                        [browser, url],
                        shell=False,
                        creationflags=DETACHED_PROCESS | CREATE_NEW_PROCESS_GROUP,
                        close_fds=True,
                    )
                    return f"opened:browser:{Path(browser).name}"
                except Exception as exc:
                    errors.append(f"browser:{exc}")

            # 3. cmd /c start "" "<url>"
            try:
                subprocess.Popen(
                    ["cmd", "/c", "start", "", url],
                    shell=False,
                    creationflags=CREATE_NO_WINDOW | DETACHED_PROCESS,
                    close_fds=True,
                )
                return "opened:cmd_start"
            except Exception as exc:
                errors.append(f"cmd_start:{exc}")

            # 4. os.startfile
            try:
                os.startfile(url)  # type: ignore[attr-defined]
                return "opened:startfile"
            except Exception as exc:
                errors.append(f"startfile:{exc}")

        try:
            ok = webbrowser.open(url, new=2)
            if ok:
                return "opened:webbrowser"
            errors.append("webbrowser_returned_false")
        except Exception as exc:
            errors.append(f"webbrowser:{exc}")

        return "error:" + "; ".join(errors)

    def open_app(self, app_name: str) -> str:
        _ensure_com()
        raw = (app_name or "").strip()
        key = raw.lower()
        if not key:
            return "error:empty_app_name"

        if not IS_WINDOWS:
            exe = shutil.which(key)
            if exe:
                subprocess.Popen([exe])
                return f"opened:{exe}"
            return "error:app_not_found"

        # 1. Known aliases (URLs, URI schemes, system executables)
        for cand in WINDOWS_APP_ALIASES.get(key, []):
            if cand.startswith(("http://", "https://")):
                return self.open_url(cand)
            is_drive_path = len(cand) >= 3 and cand[1] == ":" and cand[2] in ("\\", "/")
            if not is_drive_path and (cand.endswith(":") or ":" in cand[:24]):
                rc = _shell_open(cand)
                if rc > 32:
                    return f"opened:uri:{cand}"
                continue
            if Path(cand).exists():
                rc = _shell_open(cand)
                if rc > 32:
                    return f"opened:{Path(cand).name}"
            found = shutil.which(cand)
            if found:
                subprocess.Popen(
                    [found],
                    shell=False,
                    creationflags=DETACHED_PROCESS | CREATE_NEW_PROCESS_GROUP,
                    close_fds=True,
                )
                return f"opened:{Path(found).name}"
            reg_path = _lookup_app_path_registry(cand)
            if reg_path:
                rc = _shell_open(reg_path)
                if rc > 32:
                    return f"opened:reg:{Path(reg_path).name}"

        # 2. Direct PATH / Registry App Paths lookup
        direct = shutil.which(raw) or shutil.which(f"{raw}.exe")
        if direct:
            subprocess.Popen(
                [direct],
                shell=False,
                creationflags=DETACHED_PROCESS | CREATE_NEW_PROCESS_GROUP,
                close_fds=True,
            )
            return f"opened:{Path(direct).name}"
        reg_direct = _lookup_app_path_registry(raw)
        if reg_direct:
            rc = _shell_open(reg_direct)
            if rc > 32:
                return f"opened:reg:{Path(reg_direct).name}"

        # 3. Windows Start Menu shortcuts (.lnk)
        start_dirs = [
            Path(os.environ.get("PROGRAMDATA", r"C:\ProgramData")) / r"Microsoft\Windows\Start Menu\Programs",
            Path(os.environ.get("APPDATA", "")) / r"Microsoft\Windows\Start Menu\Programs",
        ]
        for sdir in start_dirs:
            if not sdir.exists():
                continue
            for lnk in sdir.rglob("*.lnk"):
                if key in lnk.stem.lower():
                    rc = _shell_open(str(lnk))
                    if rc > 32:
                        return f"opened:shortcut:{lnk.stem}"

        # 4. Fallback: Windows Start Search via native SendInput
        try:
            self.hotkey(["win"])
            time.sleep(0.45)
            self.type_text(raw, press_enter=True)
            return f"launched_via_start:{raw}"
        except Exception as exc:
            return f"error:{exc}"

    def draw_strokes(
        self,
        strokes: List[Stroke],
        step_sleep_s: float = 0.008,
        on_progress: Optional[Callable[[int, int], None]] = None,
        is_cancelled: Optional[Callable[[], bool]] = None,
    ) -> int:
        completed = 0
        for stroke in strokes:
            if len(stroke) < 2:
                continue
            if is_cancelled and is_cancelled():
                break
            sx, sy = int(stroke[0][0]), int(stroke[0][1])
            if not self._smooth_move_px(sx, sy, 0.06):
                raise RuntimeError(self._uipi_hint())
            if self._mouse_button("left", True) == 0:
                raise RuntimeError(self._uipi_hint())
            try:
                for px, py in stroke[1:]:
                    if is_cancelled and is_cancelled():
                        break
                    ix, iy = int(px), int(py)
                    self._set_cursor_pos(ix, iy)
                    if on_progress:
                        on_progress(ix, iy)
                    if step_sleep_s > 0:
                        time.sleep(step_sleep_s)
                completed += 1
            finally:
                self._mouse_button("left", False)
            time.sleep(0.05)
        return completed

    def draw_built_in_or_check(self, shape_name: str, nx: float, ny: float, radius_norm: float) -> Optional[List[Stroke]]:
        cx, cy = self.norm_to_px(nx, ny)
        r = max(24.0, (max(20.0, min(460.0, radius_norm)) / 1000.0) * min(self.screen_w, self.screen_h))
        key = shape_name.strip().lower()
        if has_built_in(key):
            return generate_strokes(key, cx, cy, r, r)
        for name in (
            "scenery", "landscape", "mountain", "house", "home", "tree", "car", "cat",
            "fish", "stickman", "person", "rocket", "butterfly", "umbrella", "cloud",
            "moon", "crescent", "smiley", "smile", "face", "sun", "flower", "heart",
            "star", "spiral", "wave", "zigzag", "circle", "oval", "ellipse", "triangle",
            "square", "rect", "rectangle", "diamond", "pentagon", "hexagon", "checkmark",
            "tick", "cross", "plus", "arrow", "line",
        ):
            if key == name or (len(key.split()) <= 2 and name in key):
                return generate_strokes(name, cx, cy, r, r)
        return None

    def resolve_user_path(self, raw: str) -> Path:
        p = (raw or "").strip().strip('"')
        home = Path.home()
        shortcuts = {
            "desktop": home / "Desktop",
            "downloads": home / "Downloads",
            "documents": home / "Documents",
            "pictures": home / "Pictures",
            "videos": home / "Videos",
            "music": home / "Music",
            "home": home,
        }
        low = p.lower().replace("/", "\\")
        if low in shortcuts:
            return shortcuts[low]
        for key, base in shortcuts.items():
            if low.startswith(key + "\\"):
                return base / p[len(key) + 1:]
        return Path(os.path.expandvars(os.path.expanduser(p or str(home / "Downloads"))))

    _SENSITIVE_KEYWORDS = (
        "bank", "netbanking", "upi", "paypal", "stripe", "razorpay",
        "password", "bitwarden", "1password", "keepass", "lastpass",
        "authenticator", "otp", "cvv", "card number", "checkout",
        "wallet", "crypto", "metamask", "binance", "coinbase",
    )

    def is_sensitive_window(self, title: Optional[str] = None) -> bool:
        t = (self.get_active_window_title() if title is None else title).lower()
        return any(kw in t for kw in self._SENSITIVE_KEYWORDS)

    def _ensure_undo_stack(self) -> List[dict]:
        if not hasattr(self, "_file_undo_stack"):
            self._file_undo_stack: List[dict] = []
        return self._file_undo_stack

    def undo_stack_count(self) -> int:
        return len(self._ensure_undo_stack())

    def peek_undo_label(self) -> str:
        stack = self._ensure_undo_stack()
        return str(stack[-1].get("label", "last file move")) if stack else ""

    def undo_last_file_move(self) -> dict:
        moves = self._ensure_undo_stack()
        if not moves:
            return {"status": "no_file_move_to_undo"}
        entry = moves.pop()
        # Backward compatibility if any older tuple entry is present
        if isinstance(entry, tuple) and len(entry) == 2:
            label = f"move {Path(entry[1]).name}"
            pairs = [entry]
        else:
            label = str(entry.get("label", "file move"))
            pairs = list(entry.get("pairs") or [])

        restored: List[str] = []
        missing: List[str] = []
        conflicts: List[str] = []
        for dst_s, src_s in reversed(pairs):
            dst_p, src_p = Path(dst_s), Path(src_s)
            if not dst_p.exists():
                missing.append(str(dst_p))
                continue
            if src_p.exists():
                conflicts.append(str(src_p))
                continue
            src_p.parent.mkdir(parents=True, exist_ok=True)
            shutil.move(str(dst_p), str(src_p))
            if src_p.exists():
                restored.append(str(src_p))

        # Remove now-empty bucket folders created by sort_by_type only if safe & empty
        if isinstance(entry, dict) and entry.get("cleanup_empty_dirs"):
            for d in entry["cleanup_empty_dirs"]:
                try:
                    dp = Path(d)
                    if dp.is_dir() and not any(dp.iterdir()):
                        dp.rmdir()
                except Exception:
                    pass

        if not restored:
            return {
                "error": "undo_failed",
                "label": label,
                "missing": missing[:5],
                "conflicts": conflicts[:5],
            }
        return {
            "status": "undone_move",
            "label": label,
            "restoredCount": len(restored),
            "restored": restored[:8],
            "missing": missing[:5],
            "conflicts": conflicts[:5],
            "verified": len(missing) == 0 and len(conflicts) == 0,
            "undoRemaining": len(moves),
        }

    def file_action(self, action: str, path: str, dest: str = "", pattern: str = "*") -> dict:
        """Deterministic file organizer (list, mkdir, move, sort_by_type) with batch undo & verification."""
        act = (action or "").strip().lower()
        src = self.resolve_user_path(path)
        stack = self._ensure_undo_stack()

        if act == "list":
            if not src.exists():
                return {"error": f"not_found:{src}"}
            if not src.is_dir():
                return {"status": "ok", "file": src.name, "size": src.stat().st_size}
            items = []
            for child in sorted(src.iterdir(), key=lambda c: (not c.is_dir(), c.name.lower()))[:60]:
                items.append(f"{child.name}/" if child.is_dir() else child.name)
            return {"status": "ok", "path": str(src), "count": len(items), "items": items}

        if act == "mkdir":
            target = src if not dest else (src / dest)
            target.mkdir(parents=True, exist_ok=True)
            return {"status": "created", "path": str(target), "verified": target.is_dir()}

        if act == "move":
            if not src.exists():
                return {"error": f"source_not_found:{src}"}
            dst = self.resolve_user_path(dest)
            if src.is_dir() and pattern and pattern != "*":
                dst.mkdir(parents=True, exist_ok=True)
                batch: List[Tuple[str, str]] = []
                for f in list(src.glob(pattern)):
                    if f.is_file():
                        target = dst / f.name
                        if target.exists():
                            target = dst / f"{f.stem}_{int(time.time())}{f.suffix}"
                        shutil.move(str(f), str(target))
                        if target.exists():
                            batch.append((str(target), str(f)))
                if batch:
                    stack.append({
                        "t": time.strftime("%H:%M:%S"),
                        "label": f"move {len(batch)} {pattern} -> {dst.name}",
                        "pairs": batch,
                    })
                    del stack[:-20]
                return {
                    "status": "moved_pattern",
                    "count": len(batch),
                    "pattern": pattern,
                    "dest": str(dst),
                    "verified": all(Path(d).exists() for d, _ in batch),
                    "undoAvailable": len(stack),
                }
            if dst.exists() and dst.is_dir():
                dst = dst / src.name
            else:
                dst.parent.mkdir(parents=True, exist_ok=True)
            shutil.move(str(src), str(dst))
            verified = dst.exists() and not src.exists()
            if dst.exists():
                stack.append({
                    "t": time.strftime("%H:%M:%S"),
                    "label": f"move {src.name} -> {dst.parent.name}",
                    "pairs": [(str(dst), str(src))],
                })
                del stack[:-20]
            return {
                "status": "moved",
                "src": str(src),
                "dest": str(dst),
                "verified": verified,
                "undoAvailable": len(stack),
            }

        if act == "sort_by_type":
            if not src.is_dir():
                return {"error": f"not_a_directory:{src}"}
            buckets = {
                "PDFs": {".pdf"},
                "Documents": {".doc", ".docx", ".txt", ".rtf", ".odt", ".xls", ".xlsx", ".csv", ".ppt", ".pptx"},
                "Images": {".png", ".jpg", ".jpeg", ".gif", ".webp", ".bmp", ".svg", ".heic"},
                "Videos": {".mp4", ".mkv", ".mov", ".avi", ".webm", ".wmv"},
                "Audio": {".mp3", ".wav", ".flac", ".m4a", ".ogg"},
                "Archives": {".zip", ".rar", ".7z", ".tar", ".gz"},
                "Installers": {".exe", ".msi"},
            }
            counts: dict[str, int] = {}
            batch_pairs: List[Tuple[str, str]] = []
            created_dirs: List[str] = []
            for child in list(src.iterdir()):
                if not child.is_file():
                    continue
                ext = child.suffix.lower()
                folder = next((k for k, exts in buckets.items() if ext in exts), None)
                if not folder:
                    continue
                target_dir = src / folder
                if not target_dir.exists():
                    target_dir.mkdir(exist_ok=True)
                    created_dirs.append(str(target_dir))
                target = target_dir / child.name
                if target.exists():
                    target = target_dir / f"{child.stem}_{int(time.time())}{child.suffix}"
                shutil.move(str(child), str(target))
                if target.exists():
                    batch_pairs.append((str(target), str(child)))
                    counts[folder] = counts.get(folder, 0) + 1
            if batch_pairs:
                stack.append({
                    "t": time.strftime("%H:%M:%S"),
                    "label": f"sort_by_type {src.name} ({len(batch_pairs)} files)",
                    "pairs": batch_pairs,
                    "cleanup_empty_dirs": created_dirs,
                })
                del stack[:-20]
            return {
                "status": "sorted",
                "path": str(src),
                "moved": counts,
                "totalMoved": len(batch_pairs),
                "verified": all(Path(d).exists() for d, _ in batch_pairs),
                "undoAvailable": len(stack),
            }

        return {"error": f"unknown_file_action:{act}"}

    def run_self_test(self) -> str:
        """Tests screen capture, cursor control, and SendInput without modifying anything."""
        lines = [f"Screen: {self.screen_w}x{self.screen_h} | Admin: {is_admin()}"]
        try:
            jpeg = self.capture_jpeg(640, 60)
            lines.append(f"Screen capture: OK ({len(jpeg)//1024} KB JPEG)")
        except Exception as exc:
            lines.append(f"Screen capture: FAIL ({exc})")
        try:
            ox, oy = self._get_cursor_pos()
            tx = min(self.screen_w - 80, max(80, ox + 90))
            ty = min(self.screen_h - 80, max(80, oy + 40))
            ok1 = self._smooth_move_px(tx, ty, 0.25)
            nx, ny = self._get_cursor_pos()
            time.sleep(0.15)
            self._smooth_move_px(ox, oy, 0.2)
            moved = abs(nx - ox) > 10 or abs(ny - oy) > 10
            if ok1 and moved:
                lines.append(f"Mouse move: OK ({ox},{oy} -> {nx},{ny})")
            else:
                lines.append(f"Mouse move: BLOCKED (ok={ok1}, landed={nx},{ny})")
        except Exception as exc:
            lines.append(f"Mouse move: FAIL ({exc})")
        lines.append(f"Active window: {self.get_active_window_title() or '(none)'}")
        lines.append(f"Browser found: {_find_browser_exe() or '(default shell only)'}")
        return "\n".join(lines)
