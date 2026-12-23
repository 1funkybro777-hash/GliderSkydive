"""
High-accuracy visual UI grounding & canvas-bounds detection for Glider Desktop.

Why this exists:
A fast live voice model (gemini-4-live) eyeballing a compressed live video frame
often misses tiny 12-16px icons (YouTube Settings gear, Quality, 1080p, close X)
by 40-150 pixels. This module captures a crisp full-resolution frame right at
action time and uses a 2-pass vision grounding model:
  Pass 1: Full-resolution screen -> approximate bounding box [ymin, xmin, ymax, xmax]
  Pass 2: If the target is small, crops a 3x padded native-resolution region around
          it and re-grounds inside the zoomed crop for sub-5px click precision.
"""

from __future__ import annotations

import base64
import io
import json
import urllib.parse
from typing import Optional, Tuple

import requests
from PIL import Image

from model_manager import MODEL_MANAGER, rest_thinking_config

GROUNDING_MODELS = ("gemini-helium", "gemini-4-hydrogen", "gemini-3.5-flash-lite", "gemini-3.8-flash")


def _img_to_jpeg_b64(img: Image.Image, max_width: int = 1280, quality: int = 84) -> str:
    work = img
    if max_width > 0 and work.width > max_width:
        ratio = max_width / float(work.width)
        new_h = max(1, int(work.height * ratio))
        work = work.resize((max_width, new_h), Image.Resampling.LANCZOS)
    buf = io.BytesIO()
    work.save(buf, format="JPEG", quality=quality, subsampling=0, optimize=False)
    return base64.b64encode(buf.getvalue()).decode("ascii")


def _call_grounding_json(
    api_key: str,
    jpeg_b64: str,
    prompt: str,
    timeout: float = 10.0,
) -> Tuple[Optional[dict], str]:
    encoded_key = urllib.parse.quote(api_key.strip(), safe="")
    candidates = MODEL_MANAGER.pick_candidates("rest") or list(GROUNDING_MODELS)
    last_err = "grounding_failed"
    last_reason = ""
    tried_prev = ""
    for model in candidates:
        gen_cfg = {
            "temperature": 0.0,
            "responseMimeType": "application/json",
        }
        think_cfg = rest_thinking_config(model, MODEL_MANAGER.get_spec(model))
        if think_cfg is not None:
            gen_cfg["thinkingConfig"] = think_cfg
        body = {
            "contents": [
                {
                    "role": "user",
                    "parts": [
                        {"text": prompt},
                        {"inlineData": {"mimeType": "image/jpeg", "data": jpeg_b64}},
                    ],
                }
            ],
            "generationConfig": gen_cfg,
        }
        try:
            url = f"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent?key={encoded_key}"
            resp = requests.post(url, json=body, timeout=timeout)
            if not resp.ok:
                kind, reason = MODEL_MANAGER.mark_error("rest", model, resp.status_code, resp.text[:200])
                last_err = f"{model} HTTP {resp.status_code}: {resp.text[:160]}"
                last_reason = f"{MODEL_MANAGER.display_name(model)} {reason}"
                if kind == "fatal":
                    return None, last_err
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
                last_err = f"{model} empty response"
                tried_prev = model
                continue
            cleaned = text.strip()
            if cleaned.startswith("```"):
                cleaned = cleaned.split("\n", 1)[-1].rsplit("```", 1)[0].strip()
            parsed = json.loads(cleaned)
            if isinstance(parsed, dict):
                if tried_prev:
                    MODEL_MANAGER.mark_active("rest", model, last_reason or f"{tried_prev} fallback")
                else:
                    MODEL_MANAGER.mark_active("rest", model)
                return parsed, model
            last_err = f"{model} non-object JSON"
            tried_prev = model
        except Exception as exc:
            kind, reason = MODEL_MANAGER.mark_error("rest", model, None, str(exc))
            last_err = f"{model} error: {exc}"
            last_reason = f"{MODEL_MANAGER.display_name(model)} {reason}"
            if kind == "fatal":
                return None, last_err
            tried_prev = model
    return None, last_err


def _extract_box(parsed: dict) -> Optional[Tuple[float, float, float, float]]:
    if parsed.get("found") is False:
        return None
    box = parsed.get("box_2d")
    if not isinstance(box, list) or len(box) != 4:
        return None
    try:
        y1, x1, y2, x2 = (max(0.0, min(1000.0, float(v))) for v in box)
    except (TypeError, ValueError):
        return None
    if x2 <= x1 or y2 <= y1:
        return None
    return y1, x1, y2, x2


def locate_target(
    api_key: str,
    full_img: Image.Image,
    description: str,
) -> Tuple[Optional[int], Optional[int], str, Optional[str]]:
    """
    Finds the exact physical pixel center (px, py) of a described UI target
    using 2-pass native-res vision grounding + automatic zoom crop for small icons.
    Returns (px, py, label, error).
    """
    desc = description.strip()
    if not desc:
        return None, None, "", "empty_target_description"

    w, h = full_img.size
    prompt_p1 = (
        f"Find the EXACT interactive UI element matching: \"{desc}\".\n"
        "Return STRICT JSON ONLY:\n"
        '{"found": true, "label": "short name", "box_2d": [ymin, xmin, ymax, xmax]}\n'
        "where box_2d uses normalized 0..1000 coordinates (top=0, bottom=1000, left=0, right=1000) "
        "tightly surrounding ONLY that clickable button, icon, menu row, text box, or video thumbnail.\n"
        'If not clearly visible, return {"found": false, "label": "", "box_2d": []}.'
    )

    b64_p1 = _img_to_jpeg_b64(full_img, max_width=1280, quality=84)
    parsed, info = _call_grounding_json(api_key, b64_p1, prompt_p1)
    if parsed is None:
        return None, None, "", info

    box = _extract_box(parsed)
    if box is None:
        return None, None, "", f"target_not_found:{desc[:50]}"

    y1, x1, y2, x2 = box
    label = str(parsed.get("label") or desc)[:40]

    left = (x1 / 1000.0) * w
    top = (y1 / 1000.0) * h
    right = (x2 / 1000.0) * w
    bottom = (y2 / 1000.0) * h
    bw = right - left
    bh = bottom - top

    cx = (left + right) * 0.5
    cy = (top + bottom) * 0.5

    # Pass 2: Zoom-crop refinement ONLY for truly microscopic icons (<48x34 px) so normal
    # buttons, menu rows, and video thumbnails finish in one fast sub-second call.
    if bw < 48 or bh < 34:
        pad_x = max(140.0, bw * 2.5)
        pad_y = max(100.0, bh * 2.5)
        c_left = max(0, int(cx - pad_x))
        c_top = max(0, int(cy - pad_y))
        c_right = min(w, int(cx + pad_x))
        c_bottom = min(h, int(cy + pad_y))
        if (c_right - c_left) >= 60 and (c_bottom - c_top) >= 60:
            crop = full_img.crop((c_left, c_top, c_right, c_bottom))
            if crop.width < 800:
                scale = min(2.0, 800.0 / float(crop.width))
                crop = crop.resize((int(crop.width * scale), int(crop.height * scale)), Image.Resampling.LANCZOS)
            prompt_p2 = (
                f"This is a zoomed-in crop of the screen around: \"{desc}\".\n"
                "Find the EXACT tight bounding box of that clickable control/icon/row.\n"
                'Return STRICT JSON ONLY: {"found": true, "label": "short name", "box_2d": [ymin, xmin, ymax, xmax]} '
                "(0..1000 normalized to THIS cropped image)."
            )
            b64_p2 = _img_to_jpeg_b64(crop, max_width=960, quality=88)
            parsed2, _ = _call_grounding_json(api_key, b64_p2, prompt_p2, timeout=6.0)
            if parsed2 is not None:
                box2 = _extract_box(parsed2)
                if box2 is not None:
                    ry1, rx1, ry2, rx2 = box2
                    cw = c_right - c_left
                    ch = c_bottom - c_top
                    cx = c_left + ((rx1 + rx2) * 0.5 / 1000.0) * cw
                    cy = c_top + ((ry1 + ry2) * 0.5 / 1000.0) * ch
                    label = str(parsed2.get("label") or label)[:40]

    px = max(0, min(w - 1, int(round(cx))))
    py = max(0, min(h - 1, int(round(cy))))
    return px, py, label, None


def detect_canvas_bounds(
    api_key: str,
    full_img: Image.Image,
) -> Optional[Tuple[int, int, int, int]]:
    """
    Detects the usable blank drawing canvas rectangle (left, top, right, bottom)
    inside MS Paint, Whiteboard, Excalidraw, or browser sketch apps so strokes
    never spill onto toolbars or taskbars.
    """
    w, h = full_img.size
    prompt = (
        "Locate the blank white/light drawing canvas area (EXCLUDING ribbons, toolbars, "
        "sidebars, title bar, and Windows taskbar) where mouse strokes should be drawn.\n"
        'Return STRICT JSON ONLY: {"found": true, "box_2d": [ymin, xmin, ymax, xmax]} '
        "(0..1000 normalized). If no drawing canvas is visible, return {\"found\": false, \"box_2d\": []}."
    )
    b64 = _img_to_jpeg_b64(full_img, max_width=1280, quality=80)
    parsed, _ = _call_grounding_json(api_key, b64, prompt, timeout=10.0)
    if parsed is None:
        return None
    box = _extract_box(parsed)
    if box is None:
        return None
    y1, x1, y2, x2 = box
    left = int((x1 / 1000.0) * w)
    top = int((y1 / 1000.0) * h)
    right = int((x2 / 1000.0) * w)
    bottom = int((y2 / 1000.0) * h)
    if (right - left) < 160 or (bottom - top) < 140:
        return None
    return left, top, right, bottom


def verify_screen(
    api_key: str,
    full_img: Image.Image,
    expectation: str,
) -> Tuple[bool, str, str]:
    """
    Fast single-pass visual action verification (thinkingBudget=0).
    Checks whether the current screen visibly matches [expectation]
    (e.g. 'YouTube quality is set to 1080p', 'Hello typed in Notepad',
    'house drawing visible on canvas').
    Returns (verified, observed_summary, model_or_error).
    """
    exp = (expectation or "").strip()
    if not exp:
        return False, "empty_expectation", "empty_expectation"
    if not (api_key or "").strip():
        return False, "missing_api_key", "missing_api_key"

    prompt = (
        f"Look closely at this screenshot and verify whether the expected result ACTUALLY happened:\n"
        f"Expected: \"{exp}\"\n"
        "Be strictly honest — only set verified=true if there is clear visual evidence on screen.\n"
        "Return STRICT JSON ONLY:\n"
        '{"verified": true, "observed": "short factual description of what is actually shown"}'
    )
    b64 = _img_to_jpeg_b64(full_img, max_width=1024, quality=80)
    parsed, info = _call_grounding_json(api_key, b64, prompt, timeout=7.0)
    if parsed is None:
        return False, f"verification_unavailable ({info})", info
    verified = bool(parsed.get("verified") is True)
    observed = str(parsed.get("observed") or "").strip()[:160]
    if not observed:
        observed = "verified" if verified else "expected state not visible"
    return verified, observed, info

