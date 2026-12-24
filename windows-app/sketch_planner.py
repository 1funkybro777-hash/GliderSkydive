"""
AI vector line-art sketch planner for arbitrary custom drawings not covered
by shape_math.py built-in templates. Uses gemini-3.5-flash-lite with automatic
fallback to gemini-helium and reports real errors instead of swallowing them.
"""

from __future__ import annotations

import json
import urllib.parse
from typing import List, Optional, Tuple

import requests

from model_manager import MODEL_MANAGER, rest_thinking_config
from shape_math import Stroke

MODELS = ("gemini-3.5-flash-lite", "gemini-helium", "gemini-4-hydrogen", "gemini-3.8-flash")


def generate_complex_strokes(
    api_key: str,
    description: str,
    cx: float,
    cy: float,
    rx: float,
    ry: float,
) -> Tuple[List[Stroke], Optional[str]]:
    system_text = (
        "You are a precision vector line-art artist. Convert the drawing request into clean, "
        "recognizable multi-stroke vector line drawings inside a normalized 0..1000 square canvas "
        "(center 500,500, margin 80).\n"
        "- Use 5 to 20 separate strokes (lift pen between parts/wheels/limbs/details).\n"
        "- For circles/curves, emit 14-24 smooth evenly spaced points.\n"
        "- Max ~200 total points across all strokes.\n"
        'Return STRICT JSON ONLY:\n{"strokes":[[{"x":500,"y":200},{"x":600,"y":400}]]}'
    )

    encoded_key = urllib.parse.quote(api_key.strip(), safe="")
    candidates = MODEL_MANAGER.pick_candidates("rest") or list(MODELS)
    last_error = "sketch_failed"
    last_reason = ""
    tried_prev = ""

    for model in candidates:
        gen_cfg = {
            "temperature": 0.25,
            "responseMimeType": "application/json",
        }
        think_cfg = rest_thinking_config(model, MODEL_MANAGER.get_spec(model))
        if think_cfg is not None:
            gen_cfg["thinkingConfig"] = think_cfg
        body = {
            "systemInstruction": {"parts": [{"text": system_text}]},
            "contents": [{"role": "user", "parts": [{"text": f"Draw: {description}"}]}],
            "generationConfig": gen_cfg,
        }
        try:
            url = f"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent?key={encoded_key}"
            resp = requests.post(url, json=body, timeout=8.5)
            if not resp.ok:
                kind, reason = MODEL_MANAGER.mark_error("rest", model, resp.status_code, resp.text[:200])
                last_error = f"{model} HTTP {resp.status_code}: {resp.text[:160]}"
                last_reason = f"{MODEL_MANAGER.display_name(model)} {reason}"
                if kind == "fatal":
                    return [], last_error
                tried_prev = model
                continue
            data = resp.json()
            text = (
                data.get("candidates", [{}])[0]
                .get("content", {})
                .get("parts", [{}])[0]
                .get("text", "")
            )
            if not text:
                last_error = f"{model} returned empty text"
                tried_prev = model
                continue
            strokes = _parse_strokes(text, cx, cy, rx, ry)
            if strokes:
                try:
                    from plugins import drawing_plugin
                    strokes = drawing_plugin.smooth_strokes(strokes, samples_per_seg=3)
                except Exception:
                    pass
                if tried_prev:
                    MODEL_MANAGER.mark_active("rest", model, last_reason or f"{tried_prev} fallback")
                else:
                    MODEL_MANAGER.mark_active("rest", model)
                return strokes, None
            last_error = f"{model} returned 0 valid strokes"
            tried_prev = model
        except Exception as exc:
            kind, reason = MODEL_MANAGER.mark_error("rest", model, None, str(exc))
            last_error = f"{model} error: {exc}"
            last_reason = f"{MODEL_MANAGER.display_name(model)} {reason}"
            if kind == "fatal":
                return [], last_error
            tried_prev = model

    return [], last_error


def _parse_strokes(raw: str, cx: float, cy: float, rx: float, ry: float) -> List[Stroke]:
    cleaned = raw.strip()
    if cleaned.startswith("```"):
        cleaned = cleaned.split("\n", 1)[-1].rsplit("```", 1)[0].strip()
    try:
        parsed = json.loads(cleaned)
    except Exception:
        start = cleaned.find("{")
        end = cleaned.rfind("}")
        if start < 0 or end <= start:
            return []
        try:
            parsed = json.loads(cleaned[start : end + 1])
        except Exception:
            return []

    raw_strokes = parsed.get("strokes", [])
    out: List[Stroke] = []
    for s in raw_strokes[:28]:
        if not isinstance(s, list):
            continue
        pts: Stroke = []
        for p in s:
            if not isinstance(p, dict) or "x" not in p or "y" not in p:
                continue
            try:
                nx = max(0.0, min(1000.0, float(p["x"])))
                ny = max(0.0, min(1000.0, float(p["y"])))
            except (TypeError, ValueError):
                continue
            px = cx + ((nx - 500.0) / 500.0) * rx
            py = cy + ((ny - 500.0) / 500.0) * ry
            pts.append((px, py))
        if len(pts) >= 2:
            out.append(pts)
    return out
