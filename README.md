# Glider — Autonomous Gemini Live 1 Agent (Android & Windows)

A native background agent for both **Android phones** and **Windows laptops**, powered by **Gemini Live 1** (`models/gemini-live-1` with native Thinking Mode and automatic fallback to `models/gemini-4-live`).

- **Android (`android-app/`)**: Native Kotlin agent with `MediaProjection` live screen streaming, 16 kHz / 24 kHz voice I/O, `AccessibilityService` control, smooth parametric & AI vector drawing, Teaching Mode, encrypted Keystore API key entry, and a clean floating overlay (`● 00:00` stop pill + gliding cursor).
- **Windows (`windows-app/`)**: Native Python/PySide6 desktop agent with `mss` RAM-only 960px screen vision, `sounddevice` voice I/O, `pyautogui` / Unicode-safe typing / Start Menu app launching, DPAPI-encrypted API key storage, and the same clean floating overlay.

## Downloads from GitHub Actions

1. Open the **Actions** tab in this repository.
2. Optionally add a repository secret named **`GEMINI_API_KEY`** under **Settings → Secrets and variables → Actions** (you can also enter or update your key directly inside either app).
3. Download:
   - **Android APK**: **`glider-android-apk`** from **Build Glider Android APK**
   - **Windows EXE**: **`glider-windows-exe`** from **Build Glider Windows EXE**

See [`android-app/README.md`](android-app/README.md) and [`windows-app/README.md`](windows-app/README.md) for local development and build instructions.
