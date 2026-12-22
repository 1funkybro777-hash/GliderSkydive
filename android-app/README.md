# Glider — Background Gemini Agent for Android

Glider is a **background-only** Android voice & screen-control agent powered by **Gemini 4 Live** (`gemini-4-live`).

When you tap **GO**, Glider minimizes itself (`moveTaskToBack(true)`), keeps a tiny red live timer pill (`● 00:00`) at the top of your screen, watches your real Android screen via `MediaProjection`, listens to your voice via `AudioRecord`, and controls **any real Android app** (Camera, Instagram, Chrome, Photos, Settings, etc.) using a floating non-blocking cursor + Android `AccessibilityService`.

## How it works

1. **`MainActivity.kt`**: Minimal obsidian screen with one cobalt-blue **GO** button. Requests Overlay, Accessibility, Microphone, and Screen Capture permissions, then minimizes to the background.
2. **`GliderAgentService.kt`**: Foreground service (`microphone|mediaProjection`) running in the background. Captures real screen frames at `≤ 1 FPS`, streams 16 kHz PCM mic audio to Gemini, plays back 24 kHz PCM voice responses, and executes Gemini tool calls.
3. **`GliderOverlayManager.kt`**: Floating `TYPE_APPLICATION_OVERLAY` window with a clickable red timer pill (`● 00:00` to stop) and a non-touch-blocking gliding cursor + caption bubble.
4. **`GliderAccessibilityService.kt`**: Injects real gestures (`tap`, `swipeDrag`), types text (`ACTION_SET_TEXT`), navigates (`HOME`/`BACK`), and launches installed apps.
5. **`GeminiLiveClient.kt`**: Direct OkHttp WebSocket client to `gemini-4-live` (`v1beta`).

## Download the APK directly from GitHub

1. Push/sync this repo to your GitHub account.
2. In your GitHub repo go to **Settings → Secrets and variables → Actions** and add a secret named **`GEMINI_API_KEY`** with your Gemini API key.
3. Open the **Actions** tab, select **Build Glider Android APK**, and run the workflow.
4. Download the **`glider-android-apk`** artifact and install `app-debug.apk` on your Android phone.

## Build locally in Android Studio

1. Open the `android-app/` folder in Android Studio.
2. Copy `local.properties.example` to `local.properties` and set `GEMINI_API_KEY=...`.
3. Run on a physical Android 8.0+ (`minSdk 26`) device.
4. Enable **Display over other apps** and **Glider Screen Control** (Accessibility) when prompted.
