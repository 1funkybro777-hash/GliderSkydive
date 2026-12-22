# Glider Desktop (Windows 10/11)

Native Windows companion to **Glider Android**, powered by **Gemini Live 1** (`models/gemini-live-1` with native Thinking Mode and automatic fallback to `models/gemini-4-live`).

## Features
- **Live screen vision & voice**: Streams RAM-only 960px JPEG frames and 16 kHz mic audio with 24 kHz spoken replies (zero disk/media retention).
- **Autonomous Windows control**: Smooth mouse glide, click/double/right-click, drag, scroll, Unicode/Hindi-safe typing via clipboard paste, hotkeys, app launcher (aliases, PATH, Start Menu shortcuts), URL opener, and window switching.
- **Clean floating overlay**: Click-through vector drawing canvas, gliding cursor bubble, and a top-left red emergency stop pill (`● 00:00`).
- **Smooth parametric & AI vector drawing**: Built-in templates (`circle`, `house`, `tree`, `car`, `cat`, `fish`, `rocket`, `scenery`, `butterfly`, etc.) plus `gemini-3.5-flash-lite` AI vector sketching for custom drawings.
- **Teaching Mode & Speed presets**: Deliberate, Balanced, or Fast pacing, persistent custom instructions, and highlight-only Teaching Mode.
- **DPAPI-encrypted API key storage**: Saved at `%LOCALAPPDATA%\GliderDesktop\settings.json` encrypted with your Windows account via DPAPI.

## Emergency Stop & Diagnostics
- Click the top-left red **`● 00:00`** pill, OR press **`Ctrl+Shift+X`**.
- Inside the launcher, **Diagnostics & Self-Test** provides **`Test Mouse`**, **`Test YouTube`**, **`Open Log`** (`%LOCALAPPDATA%\GliderDesktop\glider.log`), and live model/frame/action counters.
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
