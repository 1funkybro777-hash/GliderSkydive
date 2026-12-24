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


def _safe_prop(node, attr: str, default=None):
    try:
        return getattr(node, attr)
    except Exception:
        return default


def _is_visible_node(node) -> bool:
    off = _safe_prop(node, "IsOffscreen", False)
    if off is True:
        return False
    enabled = _safe_prop(node, "IsEnabled", True)
    if enabled is False:
        return False
    return True


def _control_label(node) -> str:
    name = str(_safe_prop(node, "Name", "") or "").strip()
    if name:
        return name
    help_txt = str(_safe_prop(node, "HelpText", "") or "").strip()
    if help_txt:
        return help_txt
    auto_id = str(_safe_prop(node, "AutomationId", "") or "").strip()
    if auto_id and not auto_id.isdigit():
        return auto_id
    return ""


def _score_control(name: str, query_l: str, ctrl_type: str, auto_id: str = "") -> int:
    candidates = [name.strip().lower(), auto_id.strip().lower()]
    best = 0
    clickable_bonus = 20 if ctrl_type in _CLICKABLE_TYPES else 0
    for idx, nl in enumerate(candidates):
        if not nl:
            continue
        id_penalty = 8 if idx == 1 else 0
        if nl == query_l:
            sc = 100 + clickable_bonus - id_penalty
        elif nl.startswith(query_l):
            sc = 75 + clickable_bonus - min(20, len(nl) - len(query_l)) - id_penalty
        elif query_l in nl:
            sc = 50 + clickable_bonus - min(20, len(nl) - len(query_l)) - id_penalty
        else:
            sc = 0
        if sc > best:
            best = sc
    return best


def _find_dom_root(root, max_depth: int = 4):
    """Locates the active browser DocumentControl (Windows-MCP use_dom=True pattern)."""
    stack = [(root, 0)]
    seen = 0
    while stack and seen < 90:
        node, depth = stack.pop()
        seen += 1
        ctype = str(_safe_prop(node, "ControlTypeName", "") or "")
        if ctype == "DocumentControl":
            return node
        if depth < max_depth:
            try:
                for child in reversed(node.GetChildren() or []):
                    stack.append((child, depth + 1))
            except Exception:
                continue
    return root


def find_target(query: str, max_depth: int = 6, max_nodes: int = 380) -> Optional[Tuple[int, int, str]]:
    """
    Walks the active foreground window's pruned UIA tree (ignoring offscreen/disabled
    nodes and checking Name, HelpText & AutomationId) and returns (cx, cy, label).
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
                    if not _is_visible_node(node):
                        continue
                    label = _control_label(node)
                    auto_id = str(_safe_prop(node, "AutomationId", "") or "")
                    ctype = str(_safe_prop(node, "ControlTypeName", "") or "")
                    if label or auto_id:
                        sc = _score_control(label, q, ctype, auto_id)
                        if sc > best_score:
                            rect = node.BoundingRectangle
                            if rect and rect.right > rect.left + 4 and rect.bottom > rect.top + 4:
                                cx = int((rect.left + rect.right) * 0.5)
                                cy = int((rect.top + rect.bottom) * 0.5)
                                if cx >= 0 and cy >= 0:
                                    best_score = sc
                                    best_hit = (cx, cy, (label or auto_id)[:40])
                    if depth < max_depth:
                        for child in reversed(node.GetChildren() or []):
                            stack.append((child, depth + 1))
                except Exception:
                    continue
            return best_hit
    except Exception:
        return None


def read_ui_tree(
    max_items: int = 45,
    max_depth: int = 5,
    use_dom: bool = False,
) -> List[Dict[str, object]]:
    """
    Returns compact pruned visible interactive controls with numeric IDs (Set-of-Marks style).
    When `use_dom=True`, scopes to the browser's DocumentControl (Windows-MCP pattern).
    """
    if not is_available():
        return []
    items: List[Dict[str, object]] = []
    try:
        with auto.UIAutomationInitializerInThread():
            root = auto.GetForegroundControl()
            if root is None:
                return []
            if use_dom:
                root = _find_dom_root(root)
            stack = [(root, 0)]
            seen = 0
            while stack and len(items) < max_items and seen < 340:
                node, depth = stack.pop()
                seen += 1
                try:
                    if not _is_visible_node(node):
                        continue
                    label = _control_label(node)
                    ctype = str(_safe_prop(node, "ControlTypeName", "") or "")
                    if label and ctype in _CLICKABLE_TYPES:
                        rect = node.BoundingRectangle
                        if rect and rect.right > rect.left + 4 and rect.bottom > rect.top + 4:
                            items.append({
                                "id": len(items) + 1,
                                "name": label[:45],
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
