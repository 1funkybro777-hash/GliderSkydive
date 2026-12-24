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


def to_device_coords(
    pred_x: float,
    pred_y: float,
    scale: float,
    pad_left: float = 0.0,
    pad_top: float = 0.0,
    max_w: Optional[int] = None,
    max_h: Optional[int] = None,
) -> Tuple[int, int]:
    """
    Maps coordinates predicted on a scaled/letterboxed image back into original
    device pixel coordinates (top-left pad uses pad_left=0, pad_top=0; center
    letterbox subtracts padding offsets before dividing by scale).
    """
    safe_scale = max(1e-6, float(scale))
    dx = round((float(pred_x) - float(pad_left)) / safe_scale)
    dy = round((float(pred_y) - float(pad_top)) / safe_scale)
    if max_w is not None and max_h is not None:
        dx = max(0, min(dx, int(max_w) - 1))
        dy = max(0, min(dy, int(max_h) - 1))
    return int(dx), int(dy)


def _frame_sig(img: Image.Image) -> bytes:
    """Fast 64-byte grayscale luminance signature for memoizing canvas bounds."""
    try:
        small = img.convert("L").resize((8, 8), Image.Resampling.BILINEAR)
        return bytes(small.getdata())
    except Exception:
        return b""


_CANVAS_CACHE: Tuple[bytes, float, Tuple[int, int, int, int]] = (b"", 0.0, (0, 0, 0, 0))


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
    max_iterations: int = 3,
    crop_ratio: float = 0.55,
) -> Tuple[Optional[int], Optional[int], str, Optional[str]]:
    """
    Finds the exact physical pixel center (px, py) of a described UI target
    using native-res grounding + zero-retraining Iterative Narrowing crop-and-zoom
    for small/crowded icons (up to 61% relative ScreenSpot gain per PDF guide).
    Returns (px, py, label, error).
    """
    desc = description.strip()
    if not desc:
        return None, None, "", "empty_target_description"

    orig_w, orig_h = full_img.size
    prompt_p1 = (
        f"Find the EXACT interactive UI element matching: \"{desc}\".\n"
        f"Original device size: {orig_w}x{orig_h}.\n"
        "Return STRICT JSON ONLY:\n"
        '{"found": true, "label": "short name", "box_2d": [ymin, xmin, ymax, xmax]}\n'
        "where box_2d uses normalized 0..1000 coordinates (top=0, bottom=1000, left=0, right=1000) "
        "tightly surrounding ONLY that clickable button, icon, menu row, text box, or video thumbnail.\n"
        'If not clearly visible, return {"found": false, "label": "", "box_2d": []}.'
    )

    b64_p1 = _img_to_jpeg_b64(full_img, max_width=1280, quality=84)
    parsed, info = _call_grounding_json(api_key, b64_p1, prompt_p1, timeout=8.5)
    if parsed is None:
        return None, None, "", info

    box = _extract_box(parsed)
    if box is None:
        return None, None, "", f"target_not_found:{desc[:50]}"

    y1, x1, y2, x2 = box
    label = str(parsed.get("label") or desc)[:40]

    left = (x1 / 1000.0) * orig_w
    top = (y1 / 1000.0) * orig_h
    right = (x2 / 1000.0) * orig_w
    bottom = (y2 / 1000.0) * orig_h
    bw = right - left
    bh = bottom - top

    cx = (left + right) * 0.5
    cy = (top + bottom) * 0.5

    # Iterative Narrowing (zero retraining):
    # - Large buttons/thumbnails (>96x64 px): 1 fast pass is already razor-sharp.
    # - Medium/small toolbar icons (<96x64 px): 1 zoom refinement round.
    # - Microscopic icons (<44x32 px): up to 2 progressive zoom rounds.
    extra_rounds = 0
    if bw < 44 or bh < 32:
        extra_rounds = max(0, min(2, int(max_iterations) - 1))
    elif bw < 96 or bh < 64:
        extra_rounds = max(0, min(1, int(max_iterations) - 1))

    win_w = max(240.0, bw * 5.2)
    win_h = max(180.0, bh * 5.2)

    for step in range(extra_rounds):
        c_left = max(0, int(round(cx - win_w * 0.5)))
        c_top = max(0, int(round(cy - win_h * 0.5)))
        c_right = min(orig_w, int(round(c_left + win_w)))
        c_bottom = min(orig_h, int(round(c_top + win_h)))
        c_left = max(0, c_right - int(min(orig_w, max(64.0, win_w))))
        c_top = max(0, c_bottom - int(min(orig_h, max(64.0, win_h))))
        cw = c_right - c_left
        ch = c_bottom - c_top
        if cw < 64 or ch < 64:
            break

        crop = full_img.crop((c_left, c_top, c_right, c_bottom))
        upscale = 1.0
        if crop.width < 760:
            upscale = min(2.2, 760.0 / float(crop.width))
            crop = crop.resize(
                (int(round(crop.width * upscale)), int(round(crop.height * upscale))),
                Image.Resampling.LANCZOS,
            )

        prompt_zoom = (
            f"Zoom refinement pass {step + 2} around: \"{desc}\".\n"
            "Return the EXACT tight bounding box of that clickable control/icon/row in THIS cropped view.\n"
            'STRICT JSON ONLY: {"found": true, "label": "short name", "box_2d": [ymin, xmin, ymax, xmax]} '
            "(0..1000 normalized to THIS crop)."
        )
        b64_z = _img_to_jpeg_b64(crop, max_width=920, quality=88)
        parsed_z, _ = _call_grounding_json(api_key, b64_z, prompt_zoom, timeout=5.5)
        if parsed_z is None:
            break
        box_z = _extract_box(parsed_z)
        if box_z is None:
            break

        ry1, rx1, ry2, rx2 = box_z
        pred_x = ((rx1 + rx2) * 0.5 / 1000.0) * cw * upscale
        pred_y = ((ry1 + ry2) * 0.5 / 1000.0) * ch * upscale
        local_x, local_y = to_device_coords(pred_x, pred_y, scale=upscale, pad_left=0.0, pad_top=0.0, max_w=cw, max_h=ch)
        cx = c_left + local_x
        cy = c_top + local_y
        label = str(parsed_z.get("label") or label)[:40]

        win_w = max(96.0, cw * crop_ratio)
        win_h = max(72.0, ch * crop_ratio)

    px = max(0, min(orig_w - 1, int(round(cx))))
    py = max(0, min(orig_h - 1, int(round(cy))))
    return px, py, label, None


def detect_canvas_bounds(
    api_key: str,
    full_img: Image.Image,
    cache_ttl_s: float = 12.0,
) -> Optional[Tuple[int, int, int, int]]:
    """
    Detects the usable blank drawing canvas rectangle (left, top, right, bottom)
    inside MS Paint, Whiteboard, Excalidraw, or browser sketch apps so strokes
    never spill onto toolbars or taskbars. Memoized briefly by luminance signature.
    """
    import time

    global _CANVAS_CACHE
    w, h = full_img.size
    sig = _frame_sig(full_img)
    now = time.monotonic()
    if sig and _CANVAS_CACHE[0] == sig and (now - _CANVAS_CACHE[1]) < cache_ttl_s:
        cl, ct, cr, cb = _CANVAS_CACHE[2]
        if (cr - cl) >= 160 and (cb - ct) >= 140:
            return cl, ct, cr, cb

    prompt = (
        "Locate the blank white/light drawing canvas area (EXCLUDING ribbons, toolbars, "
        "sidebars, title bar, and Windows taskbar) where mouse strokes should be drawn.\n"
        'Return STRICT JSON ONLY: {"found": true, "box_2d": [ymin, xmin, ymax, xmax]} '
        "(0..1000 normalized). If no drawing canvas is visible, return {\"found\": false, \"box_2d\": []}."
    )
    b64 = _img_to_jpeg_b64(full_img, max_width=1280, quality=80)
    parsed, _ = _call_grounding_json(api_key, b64, prompt, timeout=8.5)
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
    bounds = (left, top, right, bottom)
    if sig:
        _CANVAS_CACHE = (sig, now, bounds)
    return bounds


def verify_screen(
    api_key: str,
    full_img: Image.Image,
    expectation: str,
) -> Tuple[bool, str, str]:
    """
    Fast single-pass visual action verification.
    Checks whether the current screen visibly matches [expectation].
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
    parsed, info = _call_grounding_json(api_key, b64, prompt, timeout=6.5)
    if parsed is None:
        return False, f"verification_unavailable ({info})", info
    verified = bool(parsed.get("verified") is True)
    observed = str(parsed.get("observed") or "").strip()[:160]
    if not observed:
        observed = "verified" if verified else "expected state not visible"
    return verified, observed, info


def critique_drawing(
    api_key: str,
    full_img: Image.Image,
    subject: str,
) -> Tuple[bool, int, str, str]:
    """
    Post-draw `view_canvas` self-critique guardrail (modeled on gogoymh/drawing-mcp
    and VBMartino/svgloop). Returns (looks_good, score_0_10, critique, fix_hint).
    """
    subj = (subject or "").strip()
    if not subj or not (api_key or "").strip():
        return False, 0, "critique_skipped", ""

    prompt = (
        f"Inspect the drawn artwork/text on the canvas for target: \"{subj}\".\n"
        "Evaluate clarity, stroke continuity, alignment, and whether it spilled onto toolbars.\n"
        "Return STRICT JSON ONLY:\n"
        '{"looksGood": true, "score": 8, "critique": "concise factual assessment", "fixHint": "specific next fix or empty"}'
    )
    b64 = _img_to_jpeg_b64(full_img, max_width=1024, quality=82)
    parsed, info = _call_grounding_json(api_key, b64, prompt, timeout=6.0)
    if parsed is None:
        return False, 0, f"critique_unavailable ({info})", ""
    looks_good = bool(parsed.get("looksGood") is True)
    try:
        score = max(0, min(10, int(parsed.get("score", 0))))
    except (TypeError, ValueError):
        score = 7 if looks_good else 4
    critique = str(parsed.get("critique") or "").strip()[:140]
    fix_hint = str(parsed.get("fixHint") or "").strip()[:120]
    return looks_good, score, critique, fix_hint
