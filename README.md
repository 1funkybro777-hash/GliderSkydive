# Glider — Autonomous Gemini 4 Live Agent (Android & Windows)

A fast, lightweight background AI agent for both **Android phones** and **Windows laptops**, powered by **Gemini Live** (`models/gemini-4-live` → `gemini-live-1` → `gemini-3.8-live` → `gemini-3.1-flash-live-preview` with automatic quota fallback & mid-session switching) plus REST vision/sketch models (**Gemini Helium** → **Gemini 4 Hydrogen** → `gemini-3.5-flash-lite` → `gemini-3.8-flash`).

- **Android (`android-app/`)**: Lightweight native Kotlin agent with network-adaptive `720px` `MediaProjection` live screen streaming (OkHttp backpressure), 16 kHz / 24 kHz voice I/O, **Models & Fallback** settings card + active-model pill (`ModelManager.kt`), instant `AccessibilityService` control (with fast single-pass vision fallback), **Confirm destructive actions** gate, `verify_action` visual verification, **Task History** card (completed/failed/pending/cancelled with timestamps & Undo), smooth parametric & AI vector drawing, Teaching Mode, encrypted Keystore API key entry, and a clean floating overlay (`● 00:00` stop pill + gliding cursor).
- **Windows (`windows-app/`)**: Native Python/PySide6 desktop agent with network-adaptive JPEG screen vision (`Auto` 960–1920px, optional `Native` up to 2560px), `sounddevice` voice I/O, **Models & Fallback** settings card + active-model pill (`model_manager.py`), native Win32 `SendInput` control, single-pass `gemini-helium` / `gemini-4-hydrogen` click grounding & `verify_action` visual verification, **Confirm destructive actions** gate, **Task History** card (with inline Approve/Cancel & **Undo Last**), file organizer (`file_action` with batch-group undo), human mouse override, double-`Esc` / `Ctrl+Shift+X` hard stop, `Ctrl+Alt+M` mute, taskbar tray menu, DPAPI-encrypted API key storage, and the same clean floating overlay.

## API & Architecture Documentation

See [`docs/API_ARCHITECTURE.md`](docs/API_ARCHITECTURE.md) for the complete technical breakdown of every Gemini endpoint, model, tool declaration, adaptive streaming tier, latency budget, error-handling path, and security control across Android and Windows.

## Downloads from GitHub Actions

1. Open the **Actions** tab in this repository.
2. Optionally add a repository secret named **`GEMINI_API_KEY`** under **Settings → Secrets and variables → Actions** (you can also enter or update your key directly inside either app).
3. Download:
   - **Android APK**: **`glider-android-apk`** from **Build Glider Android APK**
   - **Windows EXE**: **`glider-windows-exe`** from **Build Glider Windows EXE**

See [`android-app/README.md`](android-app/README.md) and [`windows-app/README.md`](windows-app/README.md) for local development and build instructions.
