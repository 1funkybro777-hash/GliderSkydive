# Glider — Engineering Roadmap Status

Following the priority principle: **P0 (Reliability, Security, Emergency Stop) → P1 (Voice Speed, Screen Recognition, Telemetry) → P2 (Automation Accuracy & Drawing) → P3 (New Features & Cross-Device Workflows).**

## Completed — P0: Reliability, Security & Emergency Stop
- [x] **Automatic WebSocket reconnection** with exponential backoff (`1s → 2s → 4s → 6s`, up to 4 retries) on both Android ([`GeminiLiveClient.kt`](../android-app/app/src/main/java/com/glider/agent/GeminiLiveClient.kt)) and Windows ([`live_agent.py`](../windows-app/live_agent.py)); skips retry on user stop or fatal auth errors (401/403/invalid key).
- [x] **Offline-safe emergency stop**:
  - Windows: red pill, **double-`Esc`**, **`Ctrl+Shift+X`**, and `stop()` immediately flushes audio queues & clears cached frames regardless of network hangs.
  - Android: red pill + notification **`Stop`** immediately cancels pending reconnects, calls `ws.cancel()` fallback, pauses/flushes `AudioTrack`, and clears RAM frame buffers.
- [x] **Automatic sensitive-screen detection**:
  - Windows (`is_sensitive_window` in [`desktop_actions.py`](../windows-app/desktop_actions.py)): suppresses screenshot uploads, redacts tool logs (`[redacted:sensitive_window]`), flags `sensitiveScreen: true`, and blocks unconfirmed input when `Pause before risky actions` is enabled.
  - Android (`isSensitivePackage` in [`GliderAgentService.kt`](../android-app/app/src/main/java/com/glider/agent/GliderAgentService.kt)): skips frame uploads on banking/UPI/password/OTP/wallet packages and flags `sensitiveScreen: true`.
- [x] **Action history & undo**:
  - Rolling in-memory ring buffer (`system_control(action='history')`) on both platforms without storing sensitive screenshots/passwords.
  - Windows `system_control(action='undo')` reverses the last `file_action` move (up to 20) or sends `Ctrl+Z`.
- [x] **API-key protection**: Android Keystore (`EncryptedSharedPreferences`) and Windows DPAPI; prompt-injection guard in system prompts; self-uninstall blocked on Android.

## Completed — P1: Voice Speed, Screen Recognition & Performance Monitoring
- [x] **Lower audio buffering**: 50 ms mic chunks (`800` samples on Windows, `1600` bytes on Android) + `AudioTrack.PERFORMANCE_MODE_LOW_LATENCY` (`4096` buffer) on Android + tighter output queue (`maxsize=120`) on Windows.
- [x] **Duplicate frame suppression**:
  - Windows skips redundant uploads when `compute_frame_diff < 0.35` (`4.5 s` heartbeat).
  - Android uses a fast 64-byte luminance signature to skip **both** JPEG compression and upload on unchanged frames (`4.5 s` heartbeat).
- [x] **Latency & failure telemetry**: tracks `connectMs` (WS handshake), `responseMs` (response-start latency), `failed` tool count, `framesSkipped`, and `reconnects`. Displayed live in the Windows Diagnostics bar & `glider.log` (sensitive windows redacted).
- [x] **Fast synchronous Live API & single-pass grounding**: `models/gemini-4-live` `BLOCKING` mode + `gemini-3.5-flash-lite` (`thinkingBudget: 0`).
- [x] **Network-adaptive resolution**: Windows `Auto` (`960–1920px`, manual `Native` up to `2560px`), Android lightweight `720px` with OkHttp `queueSize()` backpressure.
- [x] **Post-action verification**: Windows pixel diff (`screenChanged`, `diffScore`), Android `getCurrentPackage()` polling + refreshed UI tree.

## Already Shipped from P2
- [x] Android Accessibility-first grounding (`tap_target`) before vision fallback.
- [x] Windows UI Automation (`uia_plugin`) ~50 ms lookup before vision fallback.
- [x] `SmoothDraw` (Catmull-Rom spline smoothing, 49 templates incl. `mandala`/`spirograph`/`flowchart`) + `VectorText` (English single-line stroke font) + auto canvas bounds detection on Windows.

## Planned Next — P2 (Polish) & P3 (New Features)
- [ ] **Assamese, Hindi & Unicode vector text drawing** (stroke glyphs / font-outline path extraction for Devanagari & Bengali/Assamese scripts).
- [ ] **Adjustable stroke thickness** & pressure/speed curves in `draw_mouse` / `draw_touch` / `draw_text`.
- [ ] **Stronger multi-app recovery** & app-specific retry strategies on Android/Windows.
- [ ] **Offline basic command router** (local volume/flashlight/calc/open-app without network).
- [ ] **Custom voice commands & workflow automation builder** (reusable multi-step recipes).
- [ ] **Task history dashboard** UI view (currently exposed via `system_control(action='history')`).
- [ ] **Study Mode**, **biology & chemistry diagram generator**, and **screenshot-based troubleshooting**.
- [ ] **Cross-device task continuity** (Android ↔ Windows handoff, requires cloud sync backend).
