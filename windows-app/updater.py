"""
In-App Auto-Updater for Glider Desktop (Windows).

Checks the rolling `latest` GitHub Release `version.json` for a newer Glider.exe,
downloads it to a temp path, verifies its SHA-256 checksum, and runs a clean
detached batch script that replaces the running EXE in place and relaunches it.
"""

from __future__ import annotations

import hashlib
import os
import subprocess
import sys
import tempfile
from pathlib import Path
from typing import Callable, Optional, Tuple

import requests

try:
    from _build_version import APP_VERSION, APP_VERSION_CODE  # type: ignore[import-not-found]
except Exception:
    APP_VERSION = "1.2.0"
    APP_VERSION_CODE = 120

VERSION_MANIFEST_URL = (
    "https://github.com/1funkybro777-hash/GliderSkydive/releases/download/latest/version.json"
)


def check_for_update(timeout: float = 8.0) -> Tuple[Optional[dict], Optional[str]]:
    """
    Returns (update_info_dict_or_None, error_or_None).
    When an update is available, `update_info` contains:
    `version`, `versionCode`, `exeUrl`, `exeSha256`, `notes`.
    """
    try:
        resp = requests.get(VERSION_MANIFEST_URL, timeout=timeout, headers={"User-Agent": "Glider-Updater"})
        if resp.status_code == 404:
            return None, "No published release yet (run the Release workflow on GitHub)."
        if not resp.ok:
            return None, f"Update check failed (HTTP {resp.status_code})"
        data = resp.json()
        remote_code = int(data.get("versionCode", 0))
        if remote_code > APP_VERSION_CODE and data.get("exeUrl"):
            return data, None
        return None, None
    except Exception as exc:
        return None, f"Update check error: {exc}"


def _sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest().lower()


def download_and_install_update(
    update_info: dict,
    on_progress: Optional[Callable[[int], None]] = None,
) -> Tuple[bool, str]:
    """
    Downloads the new Glider.exe, verifies SHA-256 (when provided), and replaces
    the running EXE in place via a detached cmd script.
    """
    if not getattr(sys, "frozen", False):
        return False, "Running from source — download latest EXE from GitHub Releases or run git pull."
    url = str(update_info.get("exeUrl", "")).strip()
    expected_sha = str(update_info.get("exeSha256", "")).strip().lower()
    if not url.startswith("https://"):
        return False, "Invalid update download URL."

    tmp_dir = Path(tempfile.gettempdir()) / "glider_update"
    tmp_dir.mkdir(parents=True, exist_ok=True)
    new_exe = tmp_dir / "Glider_new.exe"

    try:
        with requests.get(url, stream=True, timeout=60, headers={"User-Agent": "Glider-Updater"}) as r:
            if not r.ok:
                return False, f"Download failed (HTTP {r.status_code})"
            total = int(r.headers.get("Content-Length", "0") or 0)
            got = 0
            with new_exe.open("wb") as f:
                for chunk in r.iter_content(chunk_size=65536):
                    if not chunk:
                        continue
                    f.write(chunk)
                    got += len(chunk)
                    if on_progress and total > 0:
                        on_progress(min(99, int(got * 100 / total)))
        if expected_sha:
            actual = _sha256_file(new_exe)
            if actual != expected_sha:
                try:
                    new_exe.unlink()
                except Exception:
                    pass
                return False, "Checksum mismatch — update aborted for safety."

        current_exe = Path(sys.executable).resolve()
        bat_path = tmp_dir / "apply_update.bat"
        bat_content = (
            "@echo off\r\n"
            f"set PID={os.getpid()}\r\n"
            ":wait\r\n"
            "tasklist /FI \"PID eq %PID%\" 2>NUL | find \"%PID%\" >NUL\r\n"
            "if not errorlevel 1 (\r\n"
            "  timeout /t 1 /nobreak >NUL\r\n"
            "  goto wait\r\n"
            ")\r\n"
            f"move /Y \"{new_exe}\" \"{current_exe}\" >NUL\r\n"
            f"start \"\" \"{current_exe}\"\r\n"
            "del \"%~f0\"\r\n"
        )
        bat_path.write_text(bat_content, encoding="utf-8")
        creationflags = 0x08000000 | 0x00000008  # CREATE_NO_WINDOW | DETACHED_PROCESS
        subprocess.Popen(["cmd.exe", "/c", str(bat_path)], creationflags=creationflags, close_fds=True)
        if on_progress:
            on_progress(100)
        return True, f"Update v{update_info.get('version', 'new')} ready — restarting Glider..."
    except Exception as exc:
        return False, f"Update failed: {exc}"
