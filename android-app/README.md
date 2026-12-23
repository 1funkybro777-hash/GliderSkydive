# Glider — Background Gemini Agent for Android

Glider is a **background-only** Android voice & screen-control agent powered by **Gemini 4 Live** (`gemini-4-live`).

When you tap **GO**, Glider minimizes itself (`moveTaskToBack(true)`), keeps a tiny red live timer pill (`● 00:00`) at the top of your screen, watches your real Android screen via `MediaProjection`, listens to your voice via `AudioRecord`, and controls **any real Android app** (Camera, Instagram, Chrome, Photos, Settings, etc.) using a floating non-blocking cursor + Android `AccessibilityService`.

## How it works

1. **`MainActivity.kt`**: Polished launcher with toggles (including **Confirm destructive actions**, ON by default), permission status pills, a live **Task History** card (`done`/`failed`/`pending`/`cancelled` with timestamps, inline **Approve/Cancel**, and **Undo Last**), an encrypted in-app **Gemini API key** field, and **Start Glider** button.
2. **`ApiKeyStore.kt`**: Stores an optional user-provided Gemini API key encrypted with the Android Keystore (AES-GCM), falling back to the build-time `GEMINI_API_KEY`.
3. **`GliderAgentService.kt`**: Foreground service (`microphone|mediaProjection`) running in the background. Captures RAM-only 720px frames, enforces the confirmation gate, tracks undo snapshots (volume/clipboard + `Back` fallback), executes Gemini tool calls + `verify_action` visual checks, and exposes structured Task History.
4. **`GliderOverlayManager.kt`**: Floating `TYPE_APPLICATION_OVERLAY` window with a clickable red timer pill (`● 00:00` to stop) and a non-touch-blocking gliding cursor + caption bubble.
5. **`GliderAccessibilityService.kt`**: Injects real gestures (`tap`, `swipeDrag`, `drawMultiStroke`), types text (`ACTION_SET_TEXT`), navigates (`HOME`/`BACK`), and launches installed apps.
6. **`GeminiLiveClient.kt` & `GeminiPlannerClient.kt`**: OkHttp WebSocket client to `models/gemini-4-live` (fallback `models/gemini-live-1`) plus fast single-pass `locateTarget` / `verifyScreen` (`thinkingBudget: 0`).

## API key options

- **In-app (no rebuild required)**: Open Glider on your phone, paste your Gemini API key under **API Key**, and tap **Save key**. It is stored encrypted on-device via the Android Keystore and overrides any build-time key. Tap **Use built-in** / **Clear** to remove it.
- **Build-time (optional default)**: Add `GEMINI_API_KEY` as a GitHub Actions secret or in `android-app/local.properties`.

## Download the APK directly from GitHub

1. Push/sync this repo to your GitHub account.
2. Optionally, in your GitHub repo go to **Settings → Secrets and variables → Actions** and add a secret named **`GEMINI_API_KEY`** with your Gemini API key.
3. Open the **Actions** tab, select **Build Glider Android APK**, and run the workflow.
4. Download the **`glider-android-apk`** artifact and install `app-debug.apk` on your Android phone.

## Build locally in Android Studio

1. Open the `android-app/` folder in Android Studio.
2. Optionally, copy `local.properties.example` to `local.properties` and set `GEMINI_API_KEY=...` (or enter it in the app after installing).
3. Run on a physical Android 8.0+ (`minSdk 26`) device.
4. Enable **Display over other apps** and **Glider Screen Control** (Accessibility) when prompted.
