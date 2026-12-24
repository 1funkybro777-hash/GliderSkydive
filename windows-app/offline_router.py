"""
Zero-Latency Local & Offline Command Router for Glider Desktop.

Executes common commands in ~10–50 ms locally with ZERO Gemini API round-trip
and ZERO internet requirement (works both when offline and as a fast-path for
typed commands in live sessions). Returns None when a command needs AI/vision.
"""

from __future__ import annotations

import re
import urllib.parse
from typing import Any, Callable, Dict, Optional

from desktop_actions import DesktopActions
from plugins import system_plugin

_OPEN_APP_RE = re.compile(
    r"^(?:open|launch|start|kholo?)\s+([a-z0-9 .+\-]{2,32})(?:\s+(?:app|kholo|karo))?$",
    re.IGNORECASE,
)
_YT_SEARCH_RE = re.compile(
    r"^(?:(?:play|search|find)\s+)?(.+?)\s+(?:on|in|par|pe)\s+youtube$|^youtube\s+(?:search\s+)?(.+)$",
    re.IGNORECASE,
)
_VOL_SET_RE = re.compile(r"^(?:set\s+)?(?:volume|sound|awaz)\s+(?:to\s+|at\s+)?(\d{1,3})\s*%?$", re.IGNORECASE)
_BRIGHT_SET_RE = re.compile(r"^(?:set\s+)?brightness\s+(?:to\s+|at\s+)?(\d{1,3})\s*%?$", re.IGNORECASE)
_CALC_RE = re.compile(r"^(?:calc(?:ulate)?|math)\s+([0-9+\-*/().\s^%]+)$", re.IGNORECASE)


def try_execute_local(
    raw_text: str,
    actions: DesktopActions,
    on_clear_drawings: Optional[Callable[[], None]] = None,
) -> Optional[Dict[str, Any]]:
    """
    Attempts to fulfill [raw_text] locally in <50ms.
    Returns a result dict (`{"handled": True, "summary": "...", ...}`) if handled,
    or `None` to pass through to Gemini Live.
    """
    text = (raw_text or "").strip()
    if not text:
        return None
    low = text.lower().strip(" .!?")

    # Quick clear drawings
    if low in ("clear drawings", "clear screen", "clear overlay", "erase drawings"):
        if on_clear_drawings:
            on_clear_drawings()
        return {"handled": True, "offline": True, "summary": "Cleared overlay drawings"}

    # Volume controls
    if low in ("mute", "mute volume", "unmute", "toggle mute", "volume mute"):
        r = system_plugin.handle_action("volume_mute")
        return {"handled": True, "offline": True, "summary": "Toggled volume mute", "result": r}
    if low in ("volume up", "increase volume", "louder", "awaz badhao"):
        r = system_plugin.handle_action("volume_up", "4")
        return {"handled": True, "offline": True, "summary": "Volume up", "result": r}
    if low in ("volume down", "decrease volume", "quieter", "awaz kam karo"):
        r = system_plugin.handle_action("volume_down", "4")
        return {"handled": True, "offline": True, "summary": "Volume down", "result": r}
    m = _VOL_SET_RE.match(low)
    if m:
        pct = max(0, min(100, int(m.group(1))))
        r = system_plugin.handle_action("volume_set", str(pct))
        return {"handled": True, "offline": True, "summary": f"Volume set to {pct}%", "result": r}

    # Brightness control
    m = _BRIGHT_SET_RE.match(low)
    if m:
        pct = max(5, min(100, int(m.group(1))))
        r = system_plugin.handle_action("brightness_set", str(pct))
        return {"handled": True, "offline": True, "summary": f"Brightness set to {pct}%", "result": r}

    # Media playback
    if low in ("play pause", "pause", "pause music", "pause video", "resume", "play music"):
        r = system_plugin.handle_action("media_play_pause")
        return {"handled": True, "offline": True, "summary": "Toggled play/pause", "result": r}
    if low in ("next song", "next track", "next", "skip song"):
        r = system_plugin.handle_action("media_next")
        return {"handled": True, "offline": True, "summary": "Next track", "result": r}
    if low in ("previous song", "prev song", "previous track", "previous"):
        r = system_plugin.handle_action("media_prev")
        return {"handled": True, "offline": True, "summary": "Previous track", "result": r}

    # Window snap
    if low in ("snap left", "window left"):
        system_plugin.handle_action("snap_left")
        return {"handled": True, "offline": True, "summary": "Snapped window left"}
    if low in ("snap right", "window right"):
        system_plugin.handle_action("snap_right")
        return {"handled": True, "offline": True, "summary": "Snapped window right"}
    if low in ("maximize", "maximize window", "fullscreen window"):
        system_plugin.handle_action("maximize")
        return {"handled": True, "offline": True, "summary": "Maximized window"}
    if low in ("minimize", "minimize window"):
        system_plugin.handle_action("minimize")
        return {"handled": True, "offline": True, "summary": "Minimized window"}

    # Safe calculator
    m = _CALC_RE.match(text)
    if m:
        r = system_plugin.handle_action("calc", m.group(1).replace("^", "**"))
        if "result" in r:
            return {"handled": True, "offline": True, "summary": f"= {r['result']}", "result": r}

    # System status (battery, CPU, RAM)
    if low in ("battery", "battery status", "cpu", "ram", "system status", "status"):
        r = system_plugin.handle_action("status")
        parts = []
        if "battery_percent" in r:
            parts.append(f"Battery {r['battery_percent']}%")
        if "cpu_percent" in r:
            parts.append(f"CPU {r['cpu_percent']}%")
        if "ram_percent" in r:
            parts.append(f"RAM {r['ram_percent']}%")
        summary = " · ".join(parts) or "Status checked"
        return {"handled": True, "offline": True, "summary": summary, "result": r}

    # YouTube direct search (skips AI click-hunting!)
    m = _YT_SEARCH_RE.match(text)
    if m:
        q = (m.group(1) or m.group(2) or "").strip()
        if q and len(q) >= 2 and q.lower() not in ("open", "launch", "kholo"):
            url = f"https://www.youtube.com/results?search_query={urllib.parse.quote_plus(q)}"
            res = actions.open_url(url)
            if not str(res).startswith("error:"):
                return {"handled": True, "offline": False, "summary": f"Opened YouTube search: {q}"}

    # Direct app launching (zero AI latency, works 100% offline!)
    m = _OPEN_APP_RE.match(low)
    if m:
        target = m.group(1).strip()
        # Skip multi-word agentic requests like "open youtube and play funny video"
        if not any(w in target.split() for w in ("and", "then", "aur", "par", "play", "search", "find", "draw")):
            if target in ("youtube", "yt"):
                res = actions.open_url("https://www.youtube.com")
                if not str(res).startswith("error:"):
                    return {"handled": True, "offline": False, "summary": "Opened YouTube"}
            res = actions.open_app(target)
            if not str(res).startswith("error:"):
                return {"handled": True, "offline": True, "summary": f"Opened {target}"}

    return None
