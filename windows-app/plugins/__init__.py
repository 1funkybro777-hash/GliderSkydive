"""
Glider Desktop Plugin Registry.

Built-in plugins:
  - drawing_plugin: Catmull-Rom curve smoothing, single-line vector text writer,
                    20+ extra art templates, mandala, spirograph, and flowchart.
  - uia_plugin:     Windows UI Automation (0 ms exact coordinates for native buttons/menus).
  - system_plugin:  Volume (pycaw), brightness, media keys, CPU/RAM/battery (psutil),
                    clipboard, safe math calculator, and window snapping.
  - user_plugins:   Optional custom drop-in Python plugins from `%LOCALAPPDATA%/GliderDesktop/plugins/`.
"""

from __future__ import annotations

import importlib.util
from pathlib import Path
from typing import Any, Callable, Dict, List

from key_store import _config_dir
from . import drawing_plugin, system_plugin, uia_plugin

PLUGIN_INFO: List[Dict[str, str]] = [
    {"id": "drawing", "name": "SmoothDraw & VectorText", "desc": "Catmull-Rom spline smoothing, 20+ extra templates, mandala, flowchart & handwriting"},
    {"id": "uia", "name": "Windows UIA", "desc": "Instant exact button/menu grounding before vision fallback"},
    {"id": "system", "name": "System & Media", "desc": "Volume, brightness, media keys, battery/CPU/RAM, clipboard, calc & window snap"},
    {"id": "files", "name": "File Organizer", "desc": "Deterministic list/mkdir/move/sort_by_type for Desktop & Downloads"},
]


def load_user_plugins() -> List[Dict[str, Any]]:
    """
    Loads optional user drop-in plugins from `<config_dir>/plugins/*.py`.
    Each file may expose `PLUGIN_NAME` (str) and `handle_tool(action, args) -> dict`.
    """
    loaded: List[Dict[str, Any]] = []
    pdir = _config_dir() / "plugins"
    if not pdir.is_dir():
        return loaded
    for py_file in sorted(pdir.glob("*.py")):
        if py_file.name.startswith("_"):
            continue
        try:
            spec = importlib.util.spec_from_file_location(f"glider_user_{py_file.stem}", py_file)
            if spec and spec.loader:
                mod = importlib.util.module_from_spec(spec)
                spec.loader.exec_module(mod)
                handler: Callable[..., Any] | None = getattr(mod, "handle_tool", None)
                if callable(handler):
                    loaded.append({
                        "id": py_file.stem,
                        "name": str(getattr(mod, "PLUGIN_NAME", py_file.stem)),
                        "handler": handler,
                    })
        except Exception:
            continue
    return loaded


def active_plugins_summary() -> str:
    caps = ["SmoothDraw", "VectorText"]
    if uia_plugin.is_available():
        caps.append("UIA")
    caps.append("System")
    caps.append("Files")
    user = load_user_plugins()
    if user:
        caps.append(f"+{len(user)} custom")
    return " · ".join(caps)


def list_plugins() -> List[Dict[str, Any]]:
    out: List[Dict[str, Any]] = []
    for p in PLUGIN_INFO:
        item = dict(p)
        if p["id"] == "uia":
            item["available"] = uia_plugin.is_available()
        elif p["id"] == "system":
            item["capabilities"] = system_plugin.capabilities()
        else:
            item["available"] = True
        out.append(item)
    for up in load_user_plugins():
        out.append({"id": up["id"], "name": up["name"], "desc": "Custom user plugin", "available": True})
    return out


__all__ = [
    "drawing_plugin",
    "system_plugin",
    "uia_plugin",
    "active_plugins_summary",
    "list_plugins",
    "load_user_plugins",
]
