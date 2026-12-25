# Glider — Background Gemini Agent for Android

Glider is a **background-only** Android voice & screen-control agent powered by **Gemini 4 Live** (`gemini-4-live`).

When you tap **Start automating**, Glider minimizes itself (`moveTaskToBack(true)`), keeps a floating stop/pause/mute/type bar at the top of your screen, watches your real Android screen via `MediaProjection`, listens to your voice via `AudioRecord`, and controls **any real Android app** (Camera, Instagram, Chrome, Photos, Settings, etc.) using a floating non-blocking cursor + Android `AccessibilityService`.

## How it works

1. **`MainActivity.kt`**: Minimal launcher screen with toggles, permission status rows, an encrypted in-app **Gemini API key** field, and a **Start automating** button that minimizes to the background.
2. **`ApiKeyStore.kt`**: Stores an optional user-provided Gemini API key encrypted with the Android Keystore (AES-GCM), falling back to the build-time `GEMINI_API_KEY`.
3. **`GliderAgentService.kt`**: Foreground service (`microphone|mediaProjection`) running in the background. Captures real screen frames at `≤ 1 FPS`, streams 16 kHz PCM mic audio to Gemini, plays back 24 kHz PCM voice responses, and executes Gemini tool calls.
4. **`GliderOverlayManager.kt`**: Floating `TYPE_APPLICATION_OVERLAY` window with a clickable red timer pill (`● 00:00` to stop) and a non-touch-blocking gliding cursor + caption bubble.
5. **`GliderAccessibilityService.kt`**: Injects real gestures (`tap`, `swipeDrag`), types text (`ACTION_SET_TEXT`), navigates (`HOME`/`BACK`), and launches installed apps.
6. **`GeminiLiveClient.kt`**: Direct OkHttp WebSocket client to `gemini-4-live` (`v1beta`).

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
