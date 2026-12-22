"""
Real Windows desktop automation engine:
- Fast RAM-only screen capture via mss (960px wide JPEG, zero disk retention).
- Exact 0-1000 normalized coordinate mapping to primary monitor pixels.
- Smooth mouse glide, click/double/right-click, drag, scroll.
- Unicode/Hindi-safe text input (clipboard paste fallback).
- Hotkeys, app launcher (aliases + Windows Start Menu / PATH), URL opener,
  window listing & focusing, and smooth multi-stroke mouse drawing.
"""

from __future__ import annotations

import io
import os
import shutil
import subprocess
import sys
import time
import webbrowser
from pathlib import Path
from typing import Callable, List, Optional, Tuple

import mss
import pyautogui
import pyperclip
from PIL import Image

from shape_math import Stroke, generate_strokes, has_built_in

# Keep failsafe disabled only when user explicitly moves mouse? Wait: keep PyAutoGUI failsafe
# enabled (slamming mouse to top-left corner aborts immediately) for instant hardware override!
pyautogui.FAILSAFE = True
pyautogui.PAUSE = 0.02

if sys.platform == "win32":
    try:
        import pygetwindow as gw  # type: ignore
    except Exception:
        gw = None
else:
    gw = None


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
    "terminal": ["wt.exe", "powershell.exe"],
    "powershell": ["powershell.exe"],
    "task manager": ["taskmgr.exe"],
    "control panel": ["control.exe"],
    "vscode": ["code"],
    "vs code": ["code"],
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
        self._sct = None
        w, h = pyautogui.size()
        self.screen_w = int(w)
        self.screen_h = int(h)

    def set_speed_mode(self, mode: str) -> None:
        self.speed_mode = (mode or "balanced").lower()

    def move_duration_s(self) -> float:
        return {"fast": 0.08, "deliberate": 0.45}.get(self.speed_mode, 0.22)

    def settle_s(self) -> float:
        return {"fast": 0.25, "deliberate": 0.85}.get(self.speed_mode, 0.48)

    def norm_to_px(self, nx: float, ny: float) -> Tuple[int, int]:
        cx = max(0.0, min(1000.0, float(nx))) / 1000.0 * (self.screen_w - 1)
        cy = max(0.0, min(1000.0, float(ny))) / 1000.0 * (self.screen_h - 1)
        return int(cx), int(cy)

    def capture_jpeg(self, target_width: int = 960, quality: int = 70) -> bytes:
        """Captures the primary monitor strictly in RAM (zero disk retention)."""
        with mss.mss() as sct:
            monitor = sct.monitors[1] if len(sct.monitors) > 1 else sct.monitors[0]
            self.screen_w = int(monitor["width"])
            self.screen_h = int(monitor["height"])
            raw = sct.grab(monitor)
            img = Image.frombytes("RGB", raw.size, raw.bgra, "raw", "BGRX")
        if img.width > target_width:
            ratio = target_width / float(img.width)
            new_h = max(1, int(img.height * ratio))
            img = img.resize((target_width, new_h), Image.Resampling.BILINEAR)
        buf = io.BytesIO()
        img.save(buf, format="JPEG", quality=quality, optimize=False)
        return buf.getvalue()

    def get_active_window_title(self) -> str:
        if gw is None:
            return ""
        try:
            win = gw.getActiveWindow()
            return str(win.title).strip() if win and win.title else ""
        except Exception:
            return ""

    def list_windows(self, limit: int = 20) -> List[str]:
        if gw is None:
            return []
        titles: List[str] = []
        try:
            for w in gw.getAllWindows():
                t = (w.title or "").strip()
                if t and t != "Glider" and t not in titles:
                    titles.append(t[:80])
                if len(titles) >= limit:
                    break
        except Exception:
            pass
        return titles

    def focus_window(self, query: str) -> str:
        if gw is None:
            return "window_api_unavailable"
        needle = query.strip().lower()
        if not needle:
            return "empty_query"
        try:
            for w in gw.getAllWindows():
                t = (w.title or "").strip()
                if needle in t.lower():
                    if getattr(w, "isMinimized", False):
                        w.restore()
                    w.activate()
                    return f"focused:{t[:60]}"
        except Exception as exc:
            return f"error:{exc}"
        return "not_found"

    def click(self, nx: float, ny: float, button: str = "left") -> Tuple[int, int]:
        px, py = self.norm_to_px(nx, ny)
        btn = button if button in ("left", "right", "middle") else "left"
        pyautogui.moveTo(px, py, duration=self.move_duration_s(), tween=pyautogui.easeOutQuad)
        pyautogui.click(px, py, button=btn)
        return px, py

    def double_click(self, nx: float, ny: float) -> Tuple[int, int]:
        px, py = self.norm_to_px(nx, ny)
        pyautogui.moveTo(px, py, duration=self.move_duration_s(), tween=pyautogui.easeOutQuad)
        pyautogui.doubleClick(px, py)
        return px, py

    def move_mouse(self, nx: float, ny: float) -> Tuple[int, int]:
        px, py = self.norm_to_px(nx, ny)
        pyautogui.moveTo(px, py, duration=self.move_duration_s(), tween=pyautogui.easeOutQuad)
        return px, py

    def drag(self, nx1: float, ny1: float, nx2: float, ny2: float, duration_ms: float = 420) -> Tuple[int, int]:
        x1, y1 = self.norm_to_px(nx1, ny1)
        x2, y2 = self.norm_to_px(nx2, ny2)
        dur = max(0.12, min(3.0, float(duration_ms) / 1000.0))
        pyautogui.moveTo(x1, y1, duration=min(0.25, self.move_duration_s()))
        pyautogui.dragTo(x2, y2, duration=dur, button="left", tween=pyautogui.easeInOutQuad)
        return x2, y2

    def scroll(self, direction: str, amount: int = 5) -> str:
        d = (direction or "down").strip().lower()
        clicks = max(1, min(20, int(amount))) * 120
        if d == "up":
            pyautogui.scroll(clicks)
        elif d == "down":
            pyautogui.scroll(-clicks)
        elif d == "left":
            pyautogui.hscroll(-clicks)
        elif d == "right":
            pyautogui.hscroll(clicks)
        else:
            pyautogui.scroll(-clicks)
        return d

    def type_text(self, text: str, press_enter: bool = False) -> str:
        if not text:
            return "empty_text"
        is_ascii = all(ord(ch) < 128 for ch in text)
        if is_ascii and len(text) <= 80:
            pyautogui.write(text, interval=0.012)
        else:
            # Unicode/Hindi-safe paste via clipboard
            pyperclip.copy(text)
            time.sleep(0.05)
            mod = "command" if sys.platform == "darwin" else "ctrl"
            pyautogui.hotkey(mod, "v")
            time.sleep(0.05)
        if press_enter:
            pyautogui.press("enter")
        return "typed_and_entered" if press_enter else "typed"

    def hotkey(self, keys: List[str]) -> str:
        cleaned = [str(k).strip().lower() for k in keys if str(k).strip()]
        if not cleaned:
            return "empty_keys"
        # Map friendly names
        remap = {"windows": "win", "super": "win", "control": "ctrl", "escape": "esc", "return": "enter"}
        normalized = [remap.get(k, k) for k in cleaned]
        if len(normalized) == 1:
            pyautogui.press(normalized[0])
        else:
            pyautogui.hotkey(*normalized)
        return "+".join(normalized)

    def open_url(self, raw_url: str) -> str:
        url = (raw_url or "").strip()
        if not url:
            return "invalid_url"
        if "://" not in url:
            url = "https://" + url
        webbrowser.open(url, new=2)
        return "opened"

    def open_app(self, app_name: str) -> str:
        raw = (app_name or "").strip()
        key = raw.lower()
        if not key:
            return "empty_app_name"

        if sys.platform != "win32":
            exe = shutil.which(key)
            if exe:
                subprocess.Popen([exe])
                return f"opened:{exe}"
            return "app_not_found"

        # 1. Friendly aliases / URIs / URLs
        for cand in WINDOWS_APP_ALIASES.get(key, []):
            if cand.startswith(("http://", "https://")):
                webbrowser.open(cand, new=2)
                return f"opened:{cand}"
            is_drive_path = len(cand) >= 3 and cand[1] == ":" and cand[2] in ("\\", "/")
            if not is_drive_path and (cand.endswith(":") or ":" in cand[:20]):
                try:
                    os.startfile(cand)  # type: ignore[attr-defined]
                    return f"opened:{cand}"
                except Exception:
                    continue
            if Path(cand).exists():
                os.startfile(cand)  # type: ignore[attr-defined]
                return f"opened:{cand}"
            found = shutil.which(cand)
            if found:
                subprocess.Popen([found], shell=False)
                return f"opened:{found}"

        # 2. Direct PATH lookup
        direct = shutil.which(raw) or shutil.which(f"{raw}.exe")
        if direct:
            subprocess.Popen([direct], shell=False)
            return f"opened:{direct}"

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
                    try:
                        os.startfile(str(lnk))  # type: ignore[attr-defined]
                        return f"opened:{lnk.stem}"
                    except Exception:
                        continue

        # 4. Fallback: Windows Start search
        try:
            pyautogui.press("win")
            time.sleep(0.35)
            pyperclip.copy(raw)
            pyautogui.hotkey("ctrl", "v")
            time.sleep(0.45)
            pyautogui.press("enter")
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
        """Draws smooth multi-stroke paths using real left-mouse drag (lifts mouse between strokes)."""
        completed = 0
        for stroke in strokes:
            if len(stroke) < 2:
                continue
            if is_cancelled and is_cancelled():
                break
            sx, sy = int(stroke[0][0]), int(stroke[0][1])
            pyautogui.moveTo(sx, sy, duration=0.05)
            pyautogui.mouseDown(sx, sy, button="left")
            try:
                for px, py in stroke[1:]:
                    if is_cancelled and is_cancelled():
                        break
                    ix, iy = int(px), int(py)
                    pyautogui.moveTo(ix, iy, duration=0.0)
                    if on_progress:
                        on_progress(ix, iy)
                    if step_sleep_s > 0:
                        time.sleep(step_sleep_s)
                completed += 1
            finally:
                pyautogui.mouseUp(button="left")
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
