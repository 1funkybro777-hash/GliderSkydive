"""
System, Media & Productivity Plugin for Glider Desktop.

Integrates lightweight packages when installed:
  - pycaw: real Windows master volume control (fallback: Win32 media keys)
  - screen_brightness_control: real laptop brightness control
  - psutil: battery, CPU, RAM, and running app status
  - pyperclip: clipboard read/write
  - safe AST math evaluator (never uses eval())
  - native Win32 media keys & window snapping (left/right/maximize/minimize)
"""

from __future__ import annotations

import ast
import operator
import sys
from typing import Any, Dict, List

IS_WIN = sys.platform == "win32"

try:
    import psutil  # type: ignore
except Exception:
    psutil = None  # type: ignore

try:
    import pyperclip  # type: ignore
except Exception:
    pyperclip = None  # type: ignore

try:
    import screen_brightness_control as sbc  # type: ignore
except Exception:
    sbc = None  # type: ignore

try:
    from comtypes import CLSCTX_ALL  # type: ignore
    from pycaw.pycaw import AudioUtilities, IAudioEndpointVolume  # type: ignore
    _HAS_PYCAW = IS_WIN
except Exception:
    _HAS_PYCAW = False

if IS_WIN:
    import ctypes
    user32 = ctypes.windll.user32
    KEYEVENTF_KEYUP = 0x0002
    VK_MEDIA_NEXT_TRACK = 0xB0
    VK_MEDIA_PREV_TRACK = 0xB1
    VK_MEDIA_STOP = 0xB2
    VK_MEDIA_PLAY_PAUSE = 0xB3
    VK_VOLUME_MUTE = 0xAD
    VK_VOLUME_DOWN = 0xAE
    VK_VOLUME_UP = 0xAF
    VK_LWIN = 0x5B
    VK_LEFT = 0x25
    VK_UP = 0x26
    VK_RIGHT = 0x27
    VK_DOWN = 0x28


def capabilities() -> List[str]:
    caps = ["calc", "media_keys", "window_snap"]
    if psutil is not None:
        caps.append("system_status")
    if pyperclip is not None:
        caps.append("clipboard")
    if _HAS_PYCAW or IS_WIN:
        caps.append("volume")
    if sbc is not None:
        caps.append("brightness")
    return caps


def _tap_vk(vk: int) -> None:
    if not IS_WIN:
        return
    user32.keybd_event(vk, 0, 0, 0)
    user32.keybd_event(vk, 0, KEYEVENTF_KEYUP, 0)


def _win_combo(arrow_vk: int) -> None:
    if not IS_WIN:
        return
    user32.keybd_event(VK_LWIN, 0, 0, 0)
    user32.keybd_event(arrow_vk, 0, 0, 0)
    user32.keybd_event(arrow_vk, 0, KEYEVENTF_KEYUP, 0)
    user32.keybd_event(VK_LWIN, 0, KEYEVENTF_KEYUP, 0)


def _get_volume_endpoint():
    devices = AudioUtilities.GetSpeakers()
    interface = devices.Activate(IAudioEndpointVolume._iid_, CLSCTX_ALL, None)
    return ctypes.cast(interface, ctypes.POINTER(IAudioEndpointVolume))


def _set_volume(level: int) -> Dict[str, Any]:
    pct = max(0, min(100, int(level)))
    if _HAS_PYCAW:
        try:
            ep = _get_volume_endpoint()
            ep.SetMasterVolumeLevelScalar(pct / 100.0, None)
            ep.SetMute(0, None)
            return {"status": "ok", "volume": pct, "via": "pycaw"}
        except Exception as exc:
            return {"error": f"volume_failed:{exc}"}
    return {"error": "pycaw_unavailable"}


def _safe_eval(expr: str) -> float:
    ops = {
        ast.Add: operator.add,
        ast.Sub: operator.sub,
        ast.Mult: operator.mul,
        ast.Div: operator.truediv,
        ast.FloorDiv: operator.floordiv,
        ast.Mod: operator.mod,
        ast.Pow: operator.pow,
        ast.USub: operator.neg,
        ast.UAdd: operator.pos,
    }

    def _eval(node: ast.AST) -> float:
        if isinstance(node, ast.Expression):
            return _eval(node.body)
        if isinstance(node, ast.Constant) and isinstance(node.value, (int, float)):
            return float(node.value)
        if isinstance(node, ast.BinOp) and type(node.op) in ops:
            if isinstance(node.op, ast.Pow):
                right = _eval(node.right)
                if abs(right) > 100:
                    raise ValueError("exponent_too_large")
                return float(ops[type(node.op)](_eval(node.left), right))
            return float(ops[type(node.op)](_eval(node.left), _eval(node.right)))
        if isinstance(node, ast.UnaryOp) and type(node.op) in ops:
            return float(ops[type(node.op)](_eval(node.operand)))
        raise ValueError("unsupported_expression")

    tree = ast.parse(expr.strip(), mode="eval")
    return _eval(tree)


def handle_action(action: str, value: str = "") -> Dict[str, Any]:
    act = (action or "").strip().lower()
    val = (value or "").strip()

    if act == "volume_set":
        try:
            return _set_volume(int(float(val or "50")))
        except ValueError:
            return {"error": "invalid_volume_number"}
    if act == "volume_up":
        if IS_WIN:
            for _ in range(max(1, min(10, int(float(val or "3"))))):
                _tap_vk(VK_VOLUME_UP)
            return {"status": "ok", "action": "volume_up"}
        return {"error": "windows_only"}
    if act == "volume_down":
        if IS_WIN:
            for _ in range(max(1, min(10, int(float(val or "3"))))):
                _tap_vk(VK_VOLUME_DOWN)
            return {"status": "ok", "action": "volume_down"}
        return {"error": "windows_only"}
    if act == "volume_mute":
        if _HAS_PYCAW:
            try:
                ep = _get_volume_endpoint()
                muted = not bool(ep.GetMute())
                ep.SetMute(int(muted), None)
                return {"status": "ok", "muted": muted, "via": "pycaw"}
            except Exception:
                pass
        if IS_WIN:
            _tap_vk(VK_VOLUME_MUTE)
            return {"status": "ok", "action": "volume_mute"}
        return {"error": "windows_only"}
    if act == "brightness_set":
        if sbc is None:
            return {"error": "brightness_plugin_unavailable"}
        try:
            pct = max(5, min(100, int(float(val or "70"))))
            sbc.set_brightness(pct)
            return {"status": "ok", "brightness": pct}
        except Exception as exc:
            return {"error": f"brightness_failed:{exc}"}
    if act == "media_play_pause":
        _tap_vk(VK_MEDIA_PLAY_PAUSE)
        return {"status": "ok", "action": act}
    if act == "media_next":
        _tap_vk(VK_MEDIA_NEXT_TRACK)
        return {"status": "ok", "action": act}
    if act == "media_prev":
        _tap_vk(VK_MEDIA_PREV_TRACK)
        return {"status": "ok", "action": act}
    if act == "media_stop":
        _tap_vk(VK_MEDIA_STOP)
        return {"status": "ok", "action": act}
    if act == "clipboard_get":
        if pyperclip is None:
            return {"error": "pyperclip_unavailable"}
        return {"status": "ok", "text": str(pyperclip.paste() or "")[:2000]}
    if act == "clipboard_set":
        if pyperclip is None:
            return {"error": "pyperclip_unavailable"}
        pyperclip.copy(val)
        return {"status": "ok", "length": len(val)}
    if act == "calc":
        try:
            res = _safe_eval(val)
            clean = int(res) if res.is_integer() else round(res, 6)
            return {"status": "ok", "expression": val, "result": clean}
        except Exception as exc:
            return {"error": f"calc_failed:{exc}"}
    if act == "snap_left":
        _win_combo(VK_LEFT)
        return {"status": "ok", "action": act}
    if act == "snap_right":
        _win_combo(VK_RIGHT)
        return {"status": "ok", "action": act}
    if act == "maximize":
        _win_combo(VK_UP)
        return {"status": "ok", "action": act}
    if act == "minimize":
        _win_combo(VK_DOWN)
        return {"status": "ok", "action": act}
    if act == "status":
        info: Dict[str, Any] = {"status": "ok", "capabilities": capabilities()}
        if psutil is not None:
            info["cpu_percent"] = psutil.cpu_percent(interval=0.1)
            mem = psutil.virtual_memory()
            info["ram_percent"] = mem.percent
            info["ram_free_gb"] = round(mem.available / (1024 ** 3), 2)
            bat = psutil.sensors_battery()
            if bat is not None:
                info["battery_percent"] = round(bat.percent, 1)
                info["charging"] = bool(bat.power_plugged)
        return info
    return {"error": f"unknown_system_action:{act}"}
