"""
Teaching Memory, App Cards & Notetaker Loop for Glider Desktop.

Combines three zero-GPU teaching patterns from the PDF architecture guide:
1. `App Cards` (droidrun/mobilerun + AppAgent docs): concise per-app rules &
   shortcuts loaded dynamically for the foreground window.
2. `style.md` (VBMartino/svgloop): house rules for clean vector/SVG drawing
   and stroke layout so drawings stay centered inside canvas bounds.
3. `Notetaker / Reflector` trajectory memory (Mobile-Agent-v3): capped local
   JSONL log recording (app, action, outcome, diffPct, lesson) so Glider avoids
   repeating failed actions. Sensitive windows are ALWAYS redacted.
"""

from __future__ import annotations

import json
import os
import threading
import time
from pathlib import Path
from typing import Dict, List, Optional


def _default_memory_dir() -> Path:
    base = os.environ.get("LOCALAPPDATA")
    if base:
        return Path(base) / "GliderDesktop" / "memory"
    return Path.home() / ".glider_desktop" / "memory"


DEFAULT_APP_CARDS: Dict[str, str] = {
    "youtube": (
        "Prefer open_url('https://www.youtube.com/results?search_query=...') for search. "
        "Wait for video load, hover video center to reveal Settings gear before click_target('Settings gear'). "
        "Always run verify_action after quality changes (e.g. '1080p selected')."
    ),
    "paint": (
        "Check blank canvas area before drawing (strokes auto-fit detected bounds). "
        "Prefer built-in templates or draw_svg/draw_text over raw coordinate guesses. "
        "Inspect post-draw critique score; if blurry or clipped, clear/undo and retry cleanly."
    ),
    "chrome": (
        "Use open_url for direct navigation. Call system_control('read_ui_dom') for dense web forms "
        "so you get indexed interactive controls before falling back to vision click_target."
    ),
    "edge": (
        "Use open_url for direct navigation. Prefer system_control('read_ui_dom') for browser DOM controls."
    ),
    "explorer": (
        "Prefer deterministic file_action (list/mkdir/move/sort_by_type) over drag-and-drop; "
        "always report totalMoved and remember undo is available via Undo Last."
    ),
    "notepad": (
        "Click editor area once if unfocused, then type_text with exact text (Unicode/Hindi safe). "
        "Run verify_action if user asked to confirm the exact text appeared."
    ),
}

DEFAULT_STYLE_MD = (
    "# Glider Vector Drawing Style Rules\n"
    "- Keep strokes centered inside the detected blank canvas with >= 8% padding.\n"
    "- Prefer clean geometric primitives and cubic-Bezier arcs over noisy zigzags.\n"
    "- Keep logos minimal (<= 16 clean strokes), bold contrast, zero text clutter unless requested.\n"
    "- Never output <script>, <style>, <foreignObject>, external URLs, or embedded rasters in SVG.\n"
    "- Always inspect the post-draw critique score and refine once if misaligned.\n"
)


class AppMemoryStore:
    """Thread-safe local App Cards, style.md, and Notetaker trajectory store."""

    MAX_NOTES = 40

    def __init__(self, base_dir: Optional[Path] = None) -> None:
        self._dir = base_dir or _default_memory_dir()
        self._cards_file = self._dir / "app_cards.json"
        self._style_file = self._dir / "style.md"
        self._notes_file = self._dir / "trajectory.jsonl"
        self._lock = threading.RLock()
        self._cards: Dict[str, str] = dict(DEFAULT_APP_CARDS)
        self._style_md: str = DEFAULT_STYLE_MD
        self._notes: List[Dict[str, object]] = []
        self._loaded = False

    def ensure_loaded(self) -> None:
        with self._lock:
            if self._loaded:
                return
            self._loaded = True
            try:
                self._dir.mkdir(parents=True, exist_ok=True)
                if self._cards_file.exists():
                    data = json.loads(self._cards_file.read_text(encoding="utf-8"))
                    if isinstance(data, dict):
                        for k, v in data.items():
                            ks = str(k).strip().lower()
                            vs = str(v).strip()
                            if ks and vs:
                                self._cards[ks] = vs[:500]
                else:
                    self._cards_file.write_text(
                        json.dumps(self._cards, indent=2, ensure_ascii=False),
                        encoding="utf-8",
                    )
                if self._style_file.exists():
                    txt = self._style_file.read_text(encoding="utf-8").strip()
                    if txt:
                        self._style_md = txt[:1500]
                else:
                    self._style_file.write_text(self._style_md, encoding="utf-8")
                if self._notes_file.exists():
                    lines = self._notes_file.read_text(encoding="utf-8").splitlines()[-self.MAX_NOTES:]
                    for ln in lines:
                        try:
                            obj = json.loads(ln)
                            if isinstance(obj, dict):
                                self._notes.append(obj)
                        except Exception:
                            continue
            except Exception:
                pass

    def list_cards(self) -> Dict[str, str]:
        self.ensure_loaded()
        with self._lock:
            return dict(self._cards)

    def save_card(self, app_key: str, rule: str) -> bool:
        self.ensure_loaded()
        k = (app_key or "").strip().lower()
        v = (rule or "").strip()[:500]
        if not k or not v:
            return False
        with self._lock:
            self._cards[k] = v
            try:
                self._dir.mkdir(parents=True, exist_ok=True)
                self._cards_file.write_text(
                    json.dumps(self._cards, indent=2, ensure_ascii=False),
                    encoding="utf-8",
                )
            except Exception:
                pass
        return True

    def delete_card(self, app_key: str) -> bool:
        self.ensure_loaded()
        k = (app_key or "").strip().lower()
        with self._lock:
            if k not in self._cards:
                return False
            del self._cards[k]
            try:
                self._cards_file.write_text(
                    json.dumps(self._cards, indent=2, ensure_ascii=False),
                    encoding="utf-8",
                )
            except Exception:
                pass
        return True

    def get_style_rules(self) -> str:
        self.ensure_loaded()
        with self._lock:
            return self._style_md

    def save_style_rules(self, text: str) -> None:
        self.ensure_loaded()
        clean = (text or "").strip()[:1500] or DEFAULT_STYLE_MD
        with self._lock:
            self._style_md = clean
            try:
                self._dir.mkdir(parents=True, exist_ok=True)
                self._style_file.write_text(clean, encoding="utf-8")
            except Exception:
                pass

    def record_lesson(
        self,
        app_hint: str,
        tool: str,
        ok: bool,
        lesson: str,
        diff_pct: float = 0.0,
        sensitive: bool = False,
    ) -> None:
        """Appends a compact Notetaker entry (redacting sensitive windows completely)."""
        self.ensure_loaded()
        if sensitive:
            return
        entry = {
            "t": time.strftime("%H:%M:%S"),
            "app": (app_hint or "desktop").strip().lower()[:32],
            "tool": (tool or "").strip()[:32],
            "ok": bool(ok),
            "diffPct": round(float(diff_pct), 1),
            "lesson": (lesson or "").strip()[:140],
        }
        with self._lock:
            self._notes.append(entry)
            if len(self._notes) > self.MAX_NOTES:
                del self._notes[:-self.MAX_NOTES]
            try:
                self._dir.mkdir(parents=True, exist_ok=True)
                with self._notes_file.open("w", encoding="utf-8") as fh:
                    for item in self._notes:
                        fh.write(json.dumps(item, ensure_ascii=False) + "\n")
            except Exception:
                pass

    def recent_lessons(self, app_hint: str = "", limit: int = 5) -> List[Dict[str, object]]:
        self.ensure_loaded()
        q = (app_hint or "").strip().lower()
        with self._lock:
            if q:
                hits = [n for n in self._notes if q in str(n.get("app", ""))]
                if hits:
                    return list(hits[-limit:])
            return list(self._notes[-limit:])

    def build_prompt_context(self, active_window: str = "") -> str:
        """Returns concise App Card + style rules + recent Reflector lessons for system/setup context."""
        self.ensure_loaded()
        wl = (active_window or "").lower()
        lines: List[str] = []
        with self._lock:
            matched = [(k, v) for k, v in self._cards.items() if k in wl] if wl else []
            if not matched:
                # Include top 4 core cards concisely so Gemini knows app shortcuts up front
                for k in ("youtube", "paint", "chrome", "explorer"):
                    if k in self._cards:
                        matched.append((k, self._cards[k]))
            if matched:
                lines.append("APP CARDS (learned shortcuts):")
                for k, v in matched[:5]:
                    lines.append(f"- {k}: {v}")
            # Include concise recent failure lessons so mistakes aren't repeated
            fails = [n for n in self._notes[-16:] if not n.get("ok")][-3:]
            if fails:
                lines.append("RECENT LESSONS (avoid repeating):")
                for n in fails:
                    lines.append(f"- [{n.get('app')}] {n.get('tool')}: {n.get('lesson')}")
        lines.append("DRAWING RULES:\n" + self._style_md[:420])
        return "\n".join(lines)


APP_MEMORY = AppMemoryStore()
