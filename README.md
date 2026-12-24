# Glider — Autonomous Gemini 4 Live Agent (Android & Windows)

A fast, lightweight background AI agent for both **Android phones** and **Windows laptops**, powered by **Gemini Live** (`models/gemini-4-live` → `gemini-live-1` → `gemini-3.8-live` → `gemini-3.1-flash-live-preview` with automatic quota fallback & mid-session switching) plus REST vision/sketch models (**Gemini Helium** → **Gemini 4 Hydrogen** → `gemini-3.5-flash-lite` → `gemini-3.8-flash`).

- **Android (`android-app/`)**: Full **Release APK** (`app-release.apk`) native Kotlin agent with Neo-Brutalist **5-slot UI** (`HOME · CTRL · MODEL · LOG · KEY`), Paper Cream / Dark Brutalist toggle, new paper-glider emblem, adaptive `1080p` / `Native` `MediaProjection` screen streaming (OkHttp backpressure), 16 kHz / 24 kHz voice I/O, **Models & Fallback** (`ModelManager.kt`), instant `AccessibilityService` control, **Confirm destructive actions** gate, `verify_action` verification, **Task History** & **Undo Last**, smooth vector drawing, Teaching Mode, encrypted Keystore API key vault, and a clean floating overlay (`● 00:00` stop pill + gliding cursor).
- **Windows (`windows-app/`)**: Native Python/PySide6 desktop agent matching the same Neo-Brutalist **5-slot UI**, Paper Cream / Dark Brutalist toggle, and new paper-glider emblem, with network-adaptive JPEG screen vision (`Auto` up to `1920px`, optional `Native` up to `2560px`), `sounddevice` voice I/O, **Models & Fallback** (`model_manager.py`), native Win32 `SendInput` control, single-pass `gemini-helium` / `gemini-4-hydrogen` grounding & `verify_action`, **Confirm destructive actions** gate, **Task History** & **Undo Last**, file organizer with batch undo, human mouse override, double-`Esc` / `Ctrl+Shift+X` hard stop, `Ctrl+Alt+M` mute, taskbar tray menu, DPAPI-encrypted API key vault, and floating overlay.

## API & Architecture Documentation

See [`docs/API_ARCHITECTURE.md`](docs/API_ARCHITECTURE.md) for the complete technical breakdown of every Gemini endpoint, model, tool declaration, adaptive streaming tier, latency budget, error-handling path, and security control across Android and Windows.

## Downloads from GitHub Actions

1. Open the **Actions** tab in this repository.
2. Optionally add a repository secret named **`GEMINI_API_KEY`** under **Settings → Secrets and variables → Actions** (you can also enter or update your key directly inside either app).
3. Download:
   - **Android APK**: **`glider-android-apk`** from **Build Glider Android APK**
   - **Windows EXE**: **`glider-windows-exe`** from **Build Glider Windows EXE**

See [`android-app/README.md`](android-app/README.md) and [`windows-app/README.md`](windows-app/README.md) for local development and build instructions.
