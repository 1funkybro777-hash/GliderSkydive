# Glider — Background Gemini Agent for Android

Glider is a **background-only** Android voice & screen-control agent powered by **Gemini Live** (`gemini-4-live` → `gemini-live-1` → `gemini-3.8-live` → `gemini-3.1-flash-live-preview`) plus REST vision/sketch models (**Gemini Helium** → **Gemini 4 Hydrogen** → `gemini-3.5-flash-lite` → `gemini-3.8-flash`).

When you tap **GO**, Glider minimizes itself (`moveTaskToBack(true)`), keeps a tiny red live timer pill (`● 00:00`) at the top of your screen, watches your real Android screen via `MediaProjection`, listens to your voice via `AudioRecord`, and controls **any real Android app** (Camera, Instagram, Chrome, Photos, Settings, etc.) using a floating non-blocking cursor + Android `AccessibilityService`.

## How it works

1. **`MainActivity.kt`**: Neo-Brutalist 5-slot launcher (`HOME · CTRL · MODEL · LOG · KEY`) with Paper Cream / Dark Brutalist toggle, hard offset ink shadows, hazard alert banner, **Screen Vision Quality** selector (`AUTO 1080p | NATIVE | 720p`), **Models & Fallback** slot, **Task History** & **Undo Last**, encrypted **Key Vault**, and redesigned geometric paper-glider emblem.
2. **`ApiKeyStore.kt`**: Stores an optional user-provided Gemini API key encrypted with the Android Keystore (AES-GCM), falling back to the build-time `GEMINI_API_KEY`.
3. **`ModelManager.kt`**: Enforces verified Google API surface compatibility (`Live WS` audio track vs `REST generateContent` track where Helium & Hydrogen run), persists user preferences in `SharedPreferences`, classifies errors (`fatal` auth stops immediately vs `quota`/`temporary`/`unsupported` cooldown & switch), and handles idle auto-return.
4. **`GliderAgentService.kt`**: Foreground service (`microphone|mediaProjection`) running in the background. Captures RAM-only adaptive frames (`Auto 1080p` / `Native` / `720p`), enforces the confirmation gate, handles live mid-session model switches (`ACTION_SWITCH_MODEL`), tracks undo snapshots (volume/clipboard + `Back` fallback), executes Gemini tool calls + `verify_action` visual checks, and exposes structured Task History.
5. **`GliderOverlayManager.kt`**: Floating `TYPE_APPLICATION_OVERLAY` window with a clickable red timer pill (`● 00:00` to stop) and a non-touch-blocking gliding cursor + caption bubble.
6. **`GliderAccessibilityService.kt`**: Injects real gestures (`tap`, `swipeDrag`, `drawMultiStroke`), types text (`ACTION_SET_TEXT`), navigates (`HOME`/`BACK`), and launches installed apps.
7. **`GeminiLiveClient.kt` & `GeminiPlannerClient.kt`**: OkHttp WebSocket client with automatic multi-model fallback, `goAway` rotation, and user-role context carry-over, plus fast single-pass `locateTarget` / `verifyScreen` (`thinkingLevel: "minimal"` / `"low"`).

## API key options

- **In-app (no rebuild required)**: Open Glider on your phone, go to the **KEY** slot, paste your Gemini API key, and tap **SAVE KEY**. It is stored encrypted on-device via the Android Keystore and overrides any build-time key. Tap **USE BUILT-IN** / **CLEAR** to remove it.
- **Build-time (optional default)**: Add `GEMINI_API_KEY` as a GitHub Actions secret or in `android-app/local.properties`.

## Download the Full Release APK directly from GitHub

1. Push/sync this repo to your GitHub account.
2. Optionally, in your GitHub repo go to **Settings → Secrets and variables → Actions** and add a secret named **`GEMINI_API_KEY`** with your Gemini API key.
3. Open the **Actions** tab, select **Build Glider Android APK**, and run the workflow.
4. Download the **`glider-android-apk`** artifact and install **`app-release.apk`** (full non-debuggable release build) on your Android phone.

## Build locally in Android Studio

1. Open the `android-app/` folder in Android Studio.
2. Optionally, copy `local.properties.example` to `local.properties` and set `GEMINI_API_KEY=...` (or enter it in the app after installing).
3. Run the **release** build variant on a physical Android 8.0+ (`minSdk 26`) device.
4. Enable **Display over other apps** and **Glider Screen Control** (Accessibility) when prompted.
