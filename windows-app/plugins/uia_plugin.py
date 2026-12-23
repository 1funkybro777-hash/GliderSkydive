"""
Windows UI Automation (UIA) Plugin for Glider Desktop.

Gives Glider the same instant ~50 ms exact-coordinate button lookup that
Android has via AccessibilityService — BEFORE falling back to REST vision
grounding (`vision_grounder.py`). Works natively across Windows Settings,
File Explorer, Notepad, MS Paint, Calculator, Start Menu, VS Code, Chrome/Edge
toolbars, and standard dialogs.
"""

from __future__ import annotations

import sys
from typing import Dict, List, Optional, Tuple

IS_WIN = sys.platform == "win32"

try:
    import uiautomation as auto  # type: ignore
except Exception:
    auto = None  # type: ignore

_CLICKABLE_TYPES = {
    "ButtonControl",
    "MenuItemControl",
    "TabItemControl",
    "ListItemControl",
    "HyperlinkControl",
    "CheckBoxControl",
    "RadioButtonControl",
    "ComboBoxControl",
    "EditControl",
    "TreeItemControl",
    "SplitButtonControl",
}


def is_available() -> bool:
    return IS_WIN and auto is not None


def _score_control(name: str, query_l: str, ctrl_type: str) -> int:
    nl = name.strip().lower()
    if not nl:
        return 0
    clickable_bonus = 20 if ctrl_type in _CLICKABLE_TYPES else 0
    if nl == query_l:
        return 100 + clickable_bonus
    if nl.startswith(query_l):
        return 75 + clickable_bonus - min(20, len(nl) - len(query_l))
    if query_l in nl:
        return 50 + clickable_bonus - min(20, len(nl) - len(query_l))
    return 0


def find_target(query: str, max_depth: int = 5, max_nodes: int = 320) -> Optional[Tuple[int, int, str]]:
    """
    Walks the active foreground window's UIA tree and returns (cx, cy, label)
    for the best matching visible control, or None if not found/unavailable.
    """
    if not is_available():
        return None
    q = (query or "").strip().lower()
    if len(q) < 2:
        return None
    try:
        with auto.UIAutomationInitializerInThread():
            root = auto.GetForegroundControl()
            if root is None:
                return None
            best_score = 0
            best_hit: Optional[Tuple[int, int, str]] = None
            stack = [(root, 0)]
            seen = 0
            while stack and seen < max_nodes:
                node, depth = stack.pop()
                seen += 1
                try:
                    name = node.Name or ""
                    ctype = node.ControlTypeName or ""
                    if name:
                        sc = _score_control(name, q, ctype)
                        if sc > best_score:
                            rect = node.BoundingRectangle
                            if rect and rect.right > rect.left + 4 and rect.bottom > rect.top + 4:
                                cx = int((rect.left + rect.right) * 0.5)
                                cy = int((rect.top + rect.bottom) * 0.5)
                                if cx >= 0 and cy >= 0:
                                    best_score = sc
                                    best_hit = (cx, cy, name.strip()[:40])
                    if depth < max_depth:
                        for child in reversed(node.GetChildren() or []):
                            stack.append((child, depth + 1))
                except Exception:
                    continue
            return best_hit
    except Exception:
        return None


def read_ui_tree(max_items: int = 40, max_depth: int = 4) -> List[Dict[str, object]]:
    """Returns compact visible labeled controls from the active window."""
    if not is_available():
        return []
    items: List[Dict[str, object]] = []
    try:
        with auto.UIAutomationInitializerInThread():
            root = auto.GetForegroundControl()
            if root is None:
                return []
            stack = [(root, 0)]
            seen = 0
            while stack and len(items) < max_items and seen < 280:
                node, depth = stack.pop()
                seen += 1
                try:
                    name = (node.Name or "").strip()
                    ctype = node.ControlTypeName or ""
                    if name and ctype in _CLICKABLE_TYPES:
                        rect = node.BoundingRectangle
                        if rect and rect.right > rect.left + 4 and rect.bottom > rect.top + 4:
                            items.append({
                                "name": name[:45],
                                "type": ctype.replace("Control", ""),
                                "x": int((rect.left + rect.right) * 0.5),
                                "y": int((rect.top + rect.bottom) * 0.5),
                            })
                    if depth < max_depth:
                        for child in reversed(node.GetChildren() or []):
                            stack.append((child, depth + 1))
                except Exception:
                    continue
    except Exception:
        return []
    return items
