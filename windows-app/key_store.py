"""
Persistent settings & DPAPI-encrypted Gemini API key storage for Glider Desktop.

On Windows, the custom API key is encrypted with the built-in Windows Data
Protection API (CryptProtectData / CryptUnprotectData) bound to the signed-in
Windows user account—no extra packages required and never stored as plaintext.
"""

from __future__ import annotations

import base64
import ctypes
import ctypes.wintypes
import json
import os
import sys
from pathlib import Path
from typing import Any


def _config_dir() -> Path:
    if sys.platform == "win32":
        base = os.environ.get("LOCALAPPDATA") or os.environ.get("APPDATA") or str(Path.home())
        path = Path(base) / "GliderDesktop"
    else:
        path = Path.home() / ".config" / "glider-desktop"
    path.mkdir(parents=True, exist_ok=True)
    return path


CONFIG_PATH = _config_dir() / "settings.json"


# Optional build-time default (injected by GitHub Actions only when building from secrets)
try:
    from _build_config import GEMINI_API_KEY as BUILD_GEMINI_API_KEY  # type: ignore
except Exception:
    BUILD_GEMINI_API_KEY = ""


class _DATA_BLOB(ctypes.Structure):
    _fields_ = [
        ("cbData", ctypes.wintypes.DWORD),
        ("pbData", ctypes.POINTER(ctypes.c_byte)),
    ]


def _dpapi_protect(data: bytes) -> bytes:
    if sys.platform != "win32":
        return data
    crypt32 = ctypes.windll.crypt32
    kernel32 = ctypes.windll.kernel32
    in_buf = ctypes.create_string_buffer(data, len(data))
    in_blob = _DATA_BLOB(len(data), ctypes.cast(in_buf, ctypes.POINTER(ctypes.c_byte)))
    out_blob = _DATA_BLOB()
    if not crypt32.CryptProtectData(ctypes.byref(in_blob), None, None, None, None, 0, ctypes.byref(out_blob)):
        raise OSError("Windows DPAPI CryptProtectData failed")
    try:
        return ctypes.string_at(out_blob.pbData, out_blob.cbData)
    finally:
        kernel32.LocalFree(out_blob.pbData)


def _dpapi_unprotect(data: bytes) -> bytes:
    if sys.platform != "win32":
        return data
    crypt32 = ctypes.windll.crypt32
    kernel32 = ctypes.windll.kernel32
    in_buf = ctypes.create_string_buffer(data, len(data))
    in_blob = _DATA_BLOB(len(data), ctypes.cast(in_buf, ctypes.POINTER(ctypes.c_byte)))
    out_blob = _DATA_BLOB()
    if not crypt32.CryptUnprotectData(ctypes.byref(in_blob), None, None, None, None, 0, ctypes.byref(out_blob)):
        raise OSError("Windows DPAPI CryptUnprotectData failed")
    try:
        return ctypes.string_at(out_blob.pbData, out_blob.cbData)
    finally:
        kernel32.LocalFree(out_blob.pbData)


def load_settings() -> dict[str, Any]:
    defaults: dict[str, Any] = {
        "speak_replies": True,
        "share_screen": True,
        "teaching_mode": False,
        "thinking_mode": False,
        "confirm_sensitive": True,
        "stream_mode": "auto",
        "speed_mode": "balanced",
        "voice_name": "Puck",
        "custom_instructions": "",
        "encrypted_api_key": "",
        "live_primary_model": "gemini-4-live",
        "live_fallback_order": ["gemini-live-1", "gemini-3.8-live", "gemini-3.1-flash-live-preview"],
        "rest_primary_model": "gemini-helium",
        "rest_fallback_order": ["gemini-4-hydrogen", "gemini-3.5-flash-lite", "gemini-3.8-flash"],
        "auto_fallback": True,
        "auto_return_primary": True,
        "custom_live_models": [],
        "custom_rest_models": [],
    }
    if not CONFIG_PATH.exists():
        return defaults
    try:
        data = json.loads(CONFIG_PATH.read_text(encoding="utf-8"))
        if isinstance(data, dict):
            defaults.update(data)
    except Exception:
        pass
    return defaults


def save_settings(settings: dict[str, Any]) -> None:
    CONFIG_PATH.write_text(json.dumps(settings, indent=2), encoding="utf-8")


def get_custom_api_key() -> str:
    encoded = str(load_settings().get("encrypted_api_key", "")).strip()
    if not encoded:
        return ""
    try:
        raw = base64.b64decode(encoded.encode("ascii"))
        return _dpapi_unprotect(raw).decode("utf-8").strip()
    except Exception:
        clear_custom_api_key()
        return ""


def get_default_api_key() -> str:
    env_key = os.environ.get("GEMINI_API_KEY", "").strip()
    if env_key:
        return env_key
    return str(BUILD_GEMINI_API_KEY or "").strip()


def resolve_api_key() -> str:
    return get_custom_api_key() or get_default_api_key()


def save_custom_api_key(raw_key: str) -> None:
    trimmed = raw_key.strip()
    settings = load_settings()
    if not trimmed:
        settings["encrypted_api_key"] = ""
    else:
        protected = _dpapi_protect(trimmed.encode("utf-8"))
        settings["encrypted_api_key"] = base64.b64encode(protected).decode("ascii")
    save_settings(settings)


def clear_custom_api_key() -> None:
    settings = load_settings()
    settings["encrypted_api_key"] = ""
    save_settings(settings)


def masked_preview(key: str) -> str:
    k = key.strip()
    if not k:
        return ""
    return f"{k[:4]}…{k[-4:]}" if len(k) >= 10 else "••••"
