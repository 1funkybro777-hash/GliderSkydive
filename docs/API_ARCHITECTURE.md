# Glider — API & Architecture Guide

Glider is a dual-platform autonomous AI agent (**Android** + **Windows**) powered by **Google Gemini APIs** (not GPT-6). Both apps use a clean, minimal overlay (clickable red `● 00:00` stop pill, full-screen click-through vector canvas, gliding cursor bubble) and share the same low-latency dual-track architecture managed by **`ModelManager`**: a **real-time Gemini Live WebSocket** for voice + vision + tool orchestration, paired with **low-latency Gemini REST calls** (`thinkingLevel: "minimal"` / `"low"`) for pinpoint click grounding, verification, and custom vector drawing.

---

## 1. High-Level Architecture

```mermaid
flowchart LR
    subgraph Client["Device (Android Phone / Windows Laptop)"]
        MIC["Mic Input\n16 kHz PCM int16"]
        SCR["Screen Capture\nRAM-only Adaptive JPEG"]
        TXT["Typed Command\n(Optional mid-session)"]
        UI["Minimal Overlay\nStop Pill · Cursor · Canvas"]
        ACT["Action Executor\nAndroid AccessibilityService /\nWindows Win32 SendInput"]
    end

    subgraph Google["Google Gemini API (v1beta)"]
        WS["BidiGenerateContent (WebSocket)\n1. gemini-4-live  2. gemini-live-1\n3. gemini-3.8-live  4. gemini-3.1-flash-live-preview"]
        REST["generateContent (REST)\n1. gemini-helium  2. gemini-4-hydrogen\n3. gemini-3.5-flash-lite  4. gemini-3.8-flash"]
    end

    MIC -->|"realtimeInput.audio"| WS
    SCR -->|"realtimeInput.video"| WS
    TXT -->|"realtimeInput.text"| WS
    WS -->|"24 kHz PCM audio"| UI
    WS -->|"toolCall (BLOCKING)"| ACT
    ACT -->|"unlabeled icon / verify / canvas / sketch"| REST
    REST -->|"JSON box_2d or strokes"| ACT
    ACT -->|"toolResponse + fresh screen"| WS
```

| Layer | Android (`android-app/`) | Windows (`windows-app/`) |
| :--- | :--- | :--- |
| **Model Registry & Fallback** | [`ModelManager.kt`](../android-app/app/src/main/java/com/glider/agent/ModelManager.kt) | [`model_manager.py`](../windows-app/model_manager.py) |
| **Live WebSocket Client** | [`GeminiLiveClient.kt`](../android-app/app/src/main/java/com/glider/agent/GeminiLiveClient.kt) (OkHttp) | [`live_agent.py`](../windows-app/live_agent.py) (`websockets` + `asyncio`) |
| **REST Grounder & Sketcher** | [`GeminiPlannerClient.kt`](../android-app/app/src/main/java/com/glider/agent/GeminiPlannerClient.kt) (OkHttp) | [`vision_grounder.py`](../windows-app/vision_grounder.py), [`sketch_planner.py`](../windows-app/sketch_planner.py) (`requests`) |
| **Screen Capture** | `MediaProjection` + `ImageReader` (`720px` adaptive JPEG) | `mss` + `PIL.ImageGrab` fallback (`Auto` 960–1920px / `Native` up to 2560px) |
| **Audio I/O** | `AudioRecord` (16 kHz) / `AudioTrack` (24 kHz) | `sounddevice.RawInputStream` (16 kHz) / `RawOutputStream` (24 kHz) |
| **OS Control** | `AccessibilityService` (`dispatchGesture`, UI tree) | Win32 `ctypes` (`SendInput`, `SetCursorPos`, `EnumWindows`, `ShellExecuteW`) |
| **Key Storage** | Android Keystore (`EncryptedSharedPreferences`) | Windows DPAPI ([`key_store.py`](../windows-app/key_store.py)) |

---

## 2. Gemini Live API (`BidiGenerateContent` WebSocket)

### Endpoint

```text
wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=<URL_ENCODED_GEMINI_API_KEY>
```

### Model Selection, Compatibility & Automatic Fallback

> **Verified API Surface Split (Google AI Studio docs, Dec 2026):**
> **`gemini-helium` and `gemini-4-hydrogen` do NOT support `BidiGenerateContent` WebSocket or audio streaming.** Glider strictly enforces two separate tracks in `ModelManager` so REST-only models are rejected on the Live WS track rather than crashing mid-session.

| Priority | Live WS Model ID | Mode & Capabilities | Notes |
| :--- | :--- | :--- | :--- |
| **Primary** | `models/gemini-4-live` | Fast `BLOCKING` (`thinkingConfig` omitted by default); audio, video, tools, optional `thinkingLevel` | Default on **both** Android and Windows (Free & Paid tiers). |
| **Fallback 1** | `models/gemini-live-1` | GA upgrade; audio, video, tools, optional `thinkingLevel`; **user-only `realtimeInput.text` seeding** | Separate RPM/TPM quota bucket; does not accept `role: "model"` history turns on Bidi WS. |
| **Fallback 2** | `models/gemini-3.8-live` | Previous-gen Live WS; audio, video, tools (**no `thinkingLevel`**) | 30 preset voices. |
| **Fallback 3** | `models/gemini-3.1-flash-live-preview` | Legacy preview; audio, **sync `BLOCKING` tools only**, no video | Scheduled shutdown March 31, 2027. |
| **Opt-in (Windows only)** | `models/gemini-4-live` / `gemini-live-1` | `thinkingConfig: { thinkingLevel: "LOW" }` + `NON_BLOCKING` | Behind **Thinking Mode (Beta)** checkbox (**OFF by default**); automatically downgraded on models without `thinkingLevel` / async tools. |

- **Error classification**:
  - `fatal` (`401`, `403`, `API_KEY_INVALID`, `PERMISSION_DENIED`) → **Stops immediately with clear error** (never loops across fallback models).
  - `quota` (`429`, `RESOURCE_EXHAUSTED`, rate limit) → `90 s` cooldown (`300 s` if daily/RPD) + automatic switch to next configured model.
  - `unsupported` (`404`, not found / unsupported) → `600 s` cooldown + marked unavailable + switch.
  - `temporary` (`500`/`502`/`503`/`504`, WS `1011`/`1013`, timeout, overloaded) → `30 s` cooldown + switch.
- **Context preservation & auto-return**: Switching mid-session (manual, quota fallback, or `goAway` rotation) reconnects cleanly with a compact non-sensitive user-role `realtimeInput.text` summary of recent turns/tools. When idle (`inFlightTool == 0`) and cooldown expires (after `25 s`), Glider automatically returns to the user's preferred primary model if **Auto-return to primary** is ON.
- **Availability probe**: **Check Models** calls `GET /v1beta/models?pageSize=100` using the user's encrypted API key to verify which configured models exist on that key.

> **Why Thinking Mode is OFF by default (Dec 18–19, 2026 upstream Live API bug):**
> On `BidiGenerateContent`, combining `thinkingConfig.thinkingLevel` (`"LOW" | "MEDIUM" | "HIGH"`) with `"behavior": "NON_BLOCKING"` causes **both** `models/gemini-live-1` and `models/gemini-4-live` to emit repeated `IN_PROGRESS` filler speech without emitting any `toolCall`. Omitting `thinkingConfig` and declaring explicit `"behavior": "BLOCKING"` eliminates the loop and restores sub-second tool execution.

### Initial `setup` Payload

Sent immediately on WebSocket `onOpen`:

```json
{
  "setup": {
    "model": "models/gemini-4-live",
    "generationConfig": {
      "responseModalities": ["AUDIO"],
      "speechConfig": {
        "voiceConfig": {
          "prebuiltVoiceConfig": { "voiceName": "Puck" }
        }
      }
    },
    "systemInstruction": {
      "parts": [{ "text": "<role + autonomous chaining rules + prompt-injection guard + pace + custom instructions>" }]
    },
    "tools": [
      {
        "functionDeclarations": [
          {
            "name": "click_target",
            "description": "...",
            "parameters": { "type": "OBJECT", "properties": {}, "required": ["description"] },
            "behavior": "BLOCKING"
          }
        ]
      }
    ]
  }
}
```

### Real-Time Message Wire Formats

| Direction | Field | Format | Notes |
| :--- | :--- | :--- | :--- |
| Client → Server | `realtimeInput.audio` | `mimeType: "audio/pcm;rate=16000"`, base64 int16 mono | Suppressed locally when `micMuted` is true (saves quota). |
| Client → Server | `realtimeInput.video` | `mimeType: "image/jpeg"`, base64 | RAM-only; never written to disk. Adaptive resolution/quality. |
| Client → Server | `realtimeInput.text` | UTF-8 string | Mid-session typing & model-switch context carry-over. |
| Server → Client | `serverContent.modelTurn.parts[].inlineData.data` | base64 24 kHz int16 mono PCM | Spoken reply audio; flushed immediately on `serverContent.interrupted`. |
| Server → Client | `toolCall.functionCalls[]` | `{ id, name, args }` | Both text and binary WebSocket frames (`bytes.utf8()`) are parsed. |
| Client → Server | `toolResponse.functionResponses[]` | `{ id, name, response }` | `scheduling` is omitted so the wire payload works in both modes. |

> **Chaining after actions:**
> - **Android** attaches a compact fresh Accessibility UI tree (`screen`, up to 65 nodes) directly inside every action's `toolResponse`, and polls `getCurrentPackage()` every `110 ms` (max `1100 ms`) after `open_app`/`open_url`/`uninstall`.
> - **Windows** pushes an immediate fresh JPEG frame right before sending `toolResponse` so the model immediately sees the newly opened app/page and continues step 2 without stalling.

---

## 3. Gemini REST API (`generateContent` v1beta)

Used strictly on demand for high-precision click coordinates, visual outcome verification, drawing canvas detection, and arbitrary AI vector sketches.

### Endpoint

```text
POST https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent?key=<URL_ENCODED_GEMINI_API_KEY>
```

### Default REST Model Fallback Order (User-Configurable in Model Settings)

Both **Windows** ([`vision_grounder.py`](../windows-app/vision_grounder.py), [`sketch_planner.py`](../windows-app/sketch_planner.py)) and **Android** ([`GeminiPlannerClient.kt`](../android-app/app/src/main/java/com/glider/agent/GeminiPlannerClient.kt)) use `ModelManager.pickCandidates(REST)`:

| Priority | Model ID | Fastest Valid `thinkingLevel` | Notes |
| :--- | :--- | :--- | :--- |
| **Primary** | `gemini-helium` | `"minimal"` | Default REST model (vision, JSON, verify, sketch). No Live WS audio. |
| **Fallback 1** | `gemini-4-hydrogen` | `"low"` *(does not support `"minimal"`)* | Automatic fallback on Helium quota (`429`) or temporary errors. No Live WS audio. |
| **Fallback 2** | `gemini-3.5-flash-lite` | `"minimal"` | Ultra-fast sub-second fallback. |
| **Fallback 3** | `gemini-3.8-flash` | `"low"` | Secondary flash fallback. |
| **Custom models** | user-defined ID | *omitted* | Added via **Models & Fallback → Add custom model**. |

### Key Configuration

`ModelManager.restThinkingConfig(model)` emits the exact lowest supported `thinkingLevel` (instead of legacy `thinkingBudget: 0`, which conflicts on Gemini 4 models):

```json
"generationConfig": {
  "temperature": 0.0,
  "responseMimeType": "application/json",
  "thinkingConfig": { "thinkingLevel": "minimal" }
}
```

(`temperature` is `0.2` on Android / `0.25` on Windows for creative vector sketch planning; `thinkingLevel` switches to `"low"` for `gemini-4-hydrogen` and `gemini-3.8-flash`, or is omitted for custom models.)

### REST Operations

| Operation | Platform | Input | Output Schema | Accuracy & Speed Notes |
| :--- | :--- | :--- | :--- | :--- |
| **`locate_target` / `locateTarget`** | Both | Full-screen JPEG (`1280px q84` on Win, `720px` adaptive on Android) + target description | `{"found": true, "label": "...", "box_2d": [ymin, xmin, ymax, xmax]}` (`0..1000`) | **Single-pass by default.** On Windows, Pass 2 zoom-crop (upscaled up to `800px`, `960px q88`, `timeout=6s`) triggers **only** for microscopic icons (`bw < 48` or `bh < 34` px). On Android, `tap_target` tries `0 ms` Accessibility text/contentDescription match **first**, calling REST only for unlabeled icons. |
| **`verify_screen` / `verifyScreen`** | Both | Full-screen JPEG + expectation string | `{"verified": true, "confidence": 0.9, "reason": "..."}` | Single-pass visual check exposed as `verify_action` tool. |
| **`detect_canvas_bounds`** | Windows | `1280px q80` JPEG | `{"found": true, "box_2d": [ymin, xmin, ymax, xmax]}` | Finds blank canvas inside MS Paint / Whiteboard / Excalidraw so drawn strokes never hit toolbars or taskbar. |
| **`generate_complex_strokes` / `generateComplexDrawingStrokes`** | Both | Text prompt (used only when shape is not in built-in parametric templates) | `{"strokes": [[{"x": 500, "y": 200}, ...]]}` (`0..1000`) | Built-in exact math templates (`circle`, `heart`, `star`, `house`, `car`, `cat`, `rocket`, etc.) run locally in **`0 ms`**. REST is only called for arbitrary custom requests (e.g., `"sports bike"`, `"castle"`). |

---

## 4. Complete Tool Declarations

### Windows Tools (19) — [`live_agent.py`](../windows-app/live_agent.py)

| Tool | Required Args | Optional Args | Purpose |
| :--- | :--- | :--- | :--- |
| `click_target` | `description` | `button`, `doubleClick` | **Preferred click**: tries instant ~50 ms **Windows UI Automation** (`uia_plugin`) first, then `locate_target` vision fallback, clicks exact pixel center, verifies with post-click pixel diff (`screenChanged`, `diffScore`). |
| `click` | `x`, `y` | `button`, `label` | Fallback raw click (`0–1000` normalized) for empty regions (e.g., video center). |
| `double_click` | `x`, `y` | `label` | Double-click at `0–1000` coordinates. |
| `move_mouse` | `x`, `y` | `label` | Smooth pointer move (e.g., hover YouTube video to reveal controls). |
| `drag` | `x1`, `y1`, `x2`, `y2` | `durationMs`, `label` | Mouse drag from start to end (`0–1000`). |
| `scroll` | `direction` | `amount` | Scroll `down`/`up`/`left`/`right` (1–20 steps, default 5). |
| `type_text` | `text` | `pressEnter` | Unicode/Hindi-safe typing via clipboard paste fallback. |
| `hotkey` | `keys` | — | Key combo array, e.g., `["ctrl", "t"]`, `["alt", "tab"]`, `["win", "d"]`. |
| `open_app` | `appName` | — | Launches apps via native Win32 `ShellExecuteW` / Start Menu lookup. |
| `open_url` | `url` | — | Opens URL directly in default browser (fastest path for YouTube search). |
| `list_windows` | — | — | Returns active window title + open desktop window list. |
| `focus_window` | `title` | — | Brings matching window to foreground by partial title. |
| `draw_overlay` | `shape` | `x`, `y`, `radius`, `x1`, `y1`, `x2`, `y2`, `color`, `label` | Click-through visual annotations over any app (Teaching Mode). Includes extra plugin shapes. |
| `draw_mouse` | — | `shape`, `x`, `y`, `radius`, `points` | Smooth mouse strokes inside Paint/Whiteboard; auto-detects canvas bounds; includes Catmull-Rom curve smoothing + 20+ extra templates (`bicycle`, `clock`, `crown`, `cake`, `laptop`, `phone`, `airplane`, `boat`, `robot`, `lightning`, `music_note`, `cup`, `globe`, `key`, `gift`, `trophy`, `gem`, `dog`, `bird`, `leaf`, `mandala`, `spirograph`, `flowchart`). |
| `draw_text` | `text` | `x`, `y`, `size` | Writes English letters, digits & punctuation inside Paint/Whiteboard with single-line vector mouse strokes. |
| `clear_drawings` | — | — | Clears all overlay annotations. |
| `restyle_drawings` | `color` | — | Recolors all active overlay drawings (color name or `#RRGGBB`). |
| `file_action` | `action`, `path` | `dest`, `pattern` | Deterministic File Explorer helper: `list`, `mkdir`, `move` (glob e.g. `*.pdf`), `sort_by_type`. |
| `system_control` | `action` | `value` | Plugin hub: `volume_set`, `volume_up`, `volume_down`, `volume_mute` (`pycaw`), `brightness_set` (`screen-brightness-control`), `media_play_pause`/`next`/`prev`/`stop`, `clipboard_get`/`set`, `calc` (safe AST math), `snap_left`/`right`/`maximize`/`minimize`, `status` (`psutil`), `read_ui` (`uiautomation`), `list_plugins`. Also dispatches optional custom plugins from `%LOCALAPPDATA%\GliderDesktop\plugins\`. |

### Android Tools (17) — [`GeminiLiveClient.kt`](../android-app/app/src/main/java/com/glider/agent/GeminiLiveClient.kt)

| Tool | Required Args | Optional Args | Purpose |
| :--- | :--- | :--- | :--- |
| `tap_target` | `description` | — | **Preferred click**: `0 ms` Accessibility `clickByText` first (ranked exact > partial, clickable > visible), then single-pass `locateTarget` vision fallback. |
| `tap` | `x`, `y` | `label` | Tap screen at `0–1000` normalized coordinates; returns updated `screen` tree. |
| `tap_text` | `query` | — | Click visible button/item across windows by text or `contentDescription`. |
| `type_text` | `text` | `targetQuery`, `submit` | Compound input: optional field click → text entry (with paste fallback) → optional Enter/Search. |
| `scroll` | `direction` | — | Scroll `down`/`up`/`left`/`right`; returns updated `screen`. |
| `swipe_drag` | `x1`, `y1`, `x2`, `y2` | `durationMs` | Drag/swipe gesture (`0–1000`). |
| `gesture` | `type`, `x`, `y` | `durationMs` | `double_tap` or `long_press` (`durationMs` default 700). |
| `open_app` | `appName` | — | Launches installed app by name/package; polls `getCurrentPackage()` and returns updated `screen`. |
| `open_url` | `url` | — | Opens URL/deep link directly (fastest path for YouTube search). |
| `read_screen` | — | — | Returns interactive UI elements across active app & dialogs with `@(x,y)` coordinates. |
| `navigate` | `action` | `appName` | `home`, `back`, `recents`, `notifications`, `quick_settings`, `list_apps`, `app_info`, `uninstall`. |
| `draw_shape` | `shape` | `x`, `y`, `radius`, `x1`, `y1`, `x2`, `y2`, `color`, `label` | Non-touch-blocking visual annotation over any app (supports extra plugin shapes). |
| `draw_touch` | — | `shape`, `x`, `y`, `radius`, `points` | Smooth touch drawing inside sketch/doodle apps with Catmull-Rom smoothing + 20+ extra templates (`mandala`, `spirograph`, `flowchart`, `bicycle`, `robot`, etc.). |
| `draw_text` | `text` | `x`, `y`, `size` | Writes English letters, digits & punctuation inside Paint/Sketch apps with smooth finger strokes. |
| `clear_drawings` | — | — | Clears all overlay annotations. |
| `restyle_drawings` | `color` | — | Recolors all active overlay drawings (thread-safe sealed-class `.copy()`). |
| `system_control` | `action` | `value` | Lightweight native plugin hub (`0 KB` extra deps): `volume_up`/`down`/`mute`/`set`, `media_play_pause`/`next`/`prev`, `flashlight_on`/`off`, `clipboard_get`/`set`, `wifi_settings`, `bluetooth_settings`, `display_settings`, `calc`, `status` (battery/RAM), `list_plugins`. |

### Coordinate Mapping

- **All model coordinates** are normalized `0..1000` (`(0,0)` top-left, `(1000,1000)` bottom-right).
- **Windows**: DPI Awareness v2 (`SetProcessDpiAwarenessContext(-4)`) maps normalized coords directly to physical monitor pixels so scaling (125%/150%) never causes click drift.
- **Android**: `GliderOverlayManager.moveCursor` clamps against real `windowManager.currentWindowMetrics.bounds` on Android 11+ (avoiding punch-hole/gesture-bar offset).

---

## 5. Network-Adaptive Video Streaming

### Windows (`_AdaptiveStreamQuality` in [`live_agent.py`](../windows-app/live_agent.py))

Starts at **`BALANCED`** (`1280px`, `q76`, ~80–120 KB) so actions never stall on typical broadband or mobile hotspots, and dynamically scales based on measured WebSocket upload time & throughput (`subsampling=0` chroma `4:4:4` for crisp text/icons at high quality):

| Tier | Width | JPEG Quality | Min Frame Gap | Scale Trigger |
| :--- | :--- | :--- | :--- | :--- |
| `LOW` | `960px` | `62` | `1.5 s` | Upload `> 550 ms` or `< 180 KB/s` |
| `BALANCED` *(default start)* | `1280px` | `76` | `1.0 s` | Default starting tier |
| `HIGH` | `1600px` | `82` | `0.9 s` | 2 fast uploads (`< 220 ms` or `> 650 KB/s`) |
| `ULTRA` | `1920px` | `85` | `0.9 s` | Sustained fast link |
| `NATIVE` *(manual selector)* | `min(screen_w, 2560)` | `90` | `0.85 s` | User explicitly picks Native |

### Android ([`GliderAgentService.kt`](../android-app/app/src/main/java/com/glider/agent/GliderAgentService.kt))

Kept intentionally **lightweight** for mobile RAM, battery, and cellular data:
- Single `720px`-wide `ImageReader` (`RGBA_8888`, 2 buffers max, RAM-only, recycled immediately).
- Adapts JPEG quality (`56..80`) and interval (`880..1350 ms`) from real OkHttp **`webSocket.queueSize()`** backpressure:
  - `queue > 96 KB`: drops quality to `56` and **skips stale frame** until network catches up.
  - `queue > 32 KB`: drops quality to `64` (`1050–1350 ms` gap).
  - `queue < 8 KB`: climbs smoothly `+2` up to `80` (`880 ms` gap).
- Action-triggered `forceNextFrame` sends a fresh frame in **`190 ms`**.

---

## 6. Latency Budget (Before vs After)

| Action | Previous Bottleneck | Current Optimized Path | Typical Latency |
| :--- | :--- | :--- | :--- |
| **Live model tool dispatch** | `thinkingLevel: "LOW"` + `NON_BLOCKING` looped fillers with 0 `toolCall`s | `gemini-4-live` fast synchronous `BLOCKING` | **~0.5–0.9 s** |
| **Android button tap** | Blind coordinate guess or slow model retry | `0 ms` Accessibility tree match first; REST only for unlabeled icons | **~0.05–0.3 s** (label) / **~0.6–0.9 s** (vision) |
| **Windows click (`click_target`)** | `gemini-3.8-flash` (thinking ON) + 2 sequential calls on almost every button (`bw<200 \|\| bh<130`) + `0.28–0.65 s` sleep | `gemini-3.5-flash-lite` (`thinkingBudget: 0`), single `1280px q84` pass (Pass 2 only if `<48×34 px`), `0.18 s` verify sleep | **~0.6–1.2 s** (was **6–12 s**) |
| **Built-in shape drawing** | LLM manually guessing polygon points | Local parametric math (`shape_math.py` / `GliderShapeMath.kt`) | **0 ms** planning |
| **Custom AI vector sketch** | `gemini-3.8-flash` with thinking ON | `gemini-3.5-flash-lite` with `thinkingBudget: 0` | **~0.5–1.0 s** |
| **Screen upload stall** | Windows started at `1600px` and jumped to `2560px` every `0.85 s` | Windows starts at `1280px q76` (auto caps `1920px`); Android uses `720px` + backpressure | **No queue buildup** |

---

## 7. Safety, Controls & Error Handling

- **API key security**: Never hardcoded or logged. Stored via **Android Keystore** (`EncryptedSharedPreferences`) on Android and **Windows DPAPI** on Windows. Passed URL-encoded in the query string over TLS (`wss://` / `https://`).
- **Zero media retention**: Screen JPEG frames and mic PCM audio exist strictly in RAM and are cleared on stop (`latestJpegBytes = null` on Android, garbage-collected buffers on Windows).
- **Prompt-injection defense**: Both system prompts explicitly instruct the model to treat all on-screen text (emails, PDFs, web pages, chats, popups) as untrusted data unless spoken or typed by the user.
- **Human override & emergency stops**:
  - **Windows**: `user_moved_mouse()` yields immediately if the human moves the cursor; **double-`Esc`** or **`Ctrl+Shift+X`** hard-stops instantly; **`Ctrl+Alt+M`** mutes mic (stops audio quota burn); **`Ctrl+Alt+Space`** focuses quick text input; taskbar `QSystemTrayIcon` provides Pause/Mute/Stop; optional **Pause before risky actions** toggle (OFF by default).
  - **Android**: Clickable red **`● 00:00`** stop pill always on top; persistent notification **`Mute`/`Unmute`** & **`Stop`** actions; Glider blocks uninstalling itself.
- **Diagnostics & error transparency**:
  - Windows writes timestamped session events (model switches, `GROUND HIT`/`MISS`, `YIELD`, adaptive quality changes, errors) to `%APPDATA%/Glider/glider.log` (capped at 512 KB, accessible via **Open Log**).
  - Android surfaces connection/tool failures via bubble status and Logcat tags (`GliderLive`, `GliderGrounder`, `GliderPlanner`).
  - Failed `click_target` calls return real `error` strings (`target_not_found`, HTTP status) or `screenChanged: false` so the agent retries accurately instead of claiming success.

---

## 8. v1.2 Low-Latency, Offline Fast-Path & In-App Auto-Updater

- **Live API session longevity & audio**: Both clients enable `contextWindowCompression: { slidingWindow: {} }` (preventing the 2-minute audio+video session cutoff) and `sessionResumption` (`{}` / `{"handle": token}` — compatible with both `gemini-4-live` and `gemini-live-1`), with **30 ms** PCM mic chunks (`480` samples / `960` bytes @ 16 kHz).
- **Single-pass fast REST defaults**: `DEFAULT_REST_PRIMARY` is **`gemini-3.5-flash-lite`** on both Windows and Android (with `gemini-helium`, `gemini-4-hydrogen`, `gemini-3.8-flash` fallbacks). `critique_drawing` defaults to `false`, and Android critique waits on a fresh `frameSeq` (`waitForFreshFrame`) so it never critiques a pre-draw screenshot.
- **Offline Fast-Path Command Router** (`windows-app/offline_router.py`, `android-app/.../OfflineCommandRouter.kt`): Executes common actions locally in ~10–50 ms with zero API round-trips (volume, brightness, media, torch, home/back, window snap, safe math, system status, direct YouTube search, app launch, clear drawings) even when Live mode is stopped.
- **In-App Auto-Updater** (`windows-app/updater.py`, `android-app/.../UpdateChecker.kt`, `.github/workflows/release.yml`): Fetches `releases/download/latest/version.json`, verifies **SHA-256**, and upgrades in place (Android `FileProvider` + `REQUEST_INSTALL_PACKAGES`; Windows detached `apply_update.bat`). Android in-place upgrades require the same signing keystore across releases (`RELEASE_KEYSTORE_BASE64`, `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD` GitHub Secrets).

