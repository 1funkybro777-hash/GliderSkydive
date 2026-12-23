# Glider Desktop (Windows 10/11)

Native Windows companion to **Glider Android**, powered by **Gemini Live** (`models/gemini-4-live` → `gemini-live-1` → `gemini-3.8-live` → `gemini-3.1-flash-live-preview`) with **Models & Fallback** (`model_manager.py`) and REST vision/sketch models (**Gemini Helium** → **Gemini 4 Hydrogen** → `gemini-3.5-flash-lite` → `gemini-3.8-flash`).

## Features
- **Multi-model support & automatic fallback**: Separate verified Live WS (audio/video/tools) and REST (vision/verify/sketch) tracks with manual selection, custom fallback ordering, quota (`429`) auto-switch with context carry-over, fatal auth (`401`/`403`) stop, idle auto-return, custom model IDs, and `GET /v1beta/models` availability checks. Note: `gemini-helium` and `gemini-4-hydrogen` are REST-only (no Live WS audio).
- **Network-adaptive max screen resolution**: Automatically scales live RAM-only JPEG capture from `960px q62` (`LOW`) up to full native monitor resolution (`2560px q88`, `4:4:4` chroma, `ULTRA`) using `LANCZOS` resampling—plus manual `Auto (Max) | Native | 1280p | 960p` selector.
- **2-pass vision-grounded clicking (`click_target`) + verification (`verify_action`)**: Captures full native-res frames and runs automatic zoomed-crop refinement for tiny icons (YouTube Settings gear, Quality, 1080p), tracks before/after `screenChanged` diffs on clicks/typing/drawing, and provides a single-pass `verify_action` vision check (`thinkingLevel: "minimal"` / `"low"`).
- **Autonomous Windows & File Explorer control with batch undo**: Native Win32 `SendInput`/`SetCursorPos`, Unicode/Hindi typing, hotkeys, app/URL launching, window switching, and deterministic `file_action` (`list`, `mkdir`, `move`, `sort_by_type` with disk verification and full batch-group undo).
- **Safety, Task History & desktop ergonomics**: Permission-based confirmation gate (ON by default for file moves/sorts, settings/uninstall, destructive shortcuts, and sensitive windows), live **Task History** card (completed/failed/pending/cancelled with timestamps, inline Approve/Cancel, and **Undo Last**), taskbar **system tray menu**, **human mouse override**, **mic mute (`Ctrl+Alt+M`)**, **quick type/focus (`Ctrl+Alt+Space`)**, verbal **overlay color restyling (`restyle_drawings`)**, and **prompt-injection defense**.
- **Smooth & AI vector drawing**: Auto-detects blank Paint/Whiteboard canvas bounds so strokes never spill onto toolbars; built-in templates + Helium/Hydrogen/Flash AI vector sketching.
- **Clean floating overlay**: Click-through vector drawing canvas, gliding cursor bubble, and top-left red emergency stop pill (`● 00:00`).
- **DPAPI-encrypted API key storage**: Saved at `%LOCALAPPDATA%\GliderDesktop\settings.json` encrypted with your Windows account via DPAPI.

## Shortcuts, Emergency Stop & Diagnostics
- **Hard stop**: Click the red **`● 00:00`** pill, press **`Ctrl+Shift+X`**, or tap **`Esc` twice** within 0.65 s.
- **Mute / Unmute Mic**: **`Ctrl+Alt+M`** (or launcher / tray menu) to prevent idle listening from burning API quota.
- **Type mid-session / open launcher**: **`Ctrl+Alt+Space`** or double-click the taskbar tray icon.
- **Diagnostics & Self-Test**: Launcher includes **`Test Mouse`**, **`Test YouTube`**, **`Open Log`** (`%LOCALAPPDATA%\GliderDesktop\glider.log`), live session timer, resolution readout, mic status, frame count, and action count.
- If a target window requires administrator rights (e.g., Task Manager or elevated Command Prompt), right-click `Glider.exe` → **Run as administrator**.

## Option 1: Download Prebuilt `Glider.exe` from GitHub Actions
1. Open the **Actions** tab in this repository.
2. Select **Build Glider Windows EXE** (run manually via **Run workflow** if needed).
3. Download the **`glider-windows-exe`** artifact, extract it, and run **`Glider.exe`**.
4. Enter your Gemini API key inside **Gemini API Key** (unless the repo's `GEMINI_API_KEY` secret was configured at build time).

## Option 2: Run from Source
```powershell
cd windows-app
python -m venv .venv
.venv\Scripts\activate
pip install -r requirements.txt
python main.py
```

To build a standalone EXE locally:
```powershell
pip install pyinstaller
pyinstaller --noconfirm --onefile --windowed --name Glider --icon=assets/glider.ico --add-data="assets;assets" --hidden-import=sounddevice --hidden-import=_sounddevice_data --hidden-import=websockets --collect-data sounddevice main.py
```
The compiled executable will be at `windows-app/dist/Glider.exe`.
