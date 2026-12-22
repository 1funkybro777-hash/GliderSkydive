# Glider — Background Gemini Agent for Android

A background-only native **Android (Kotlin)** agent powered by **Gemini 4 Live** (`gemini-4-live`).

Unlike a web mockup or simulated phone interface, Glider runs in the **background** over your real Android OS:

- **One-tap launch (`MainActivity.kt`)**: Shows only a cobalt-blue **GO** button. Once permissions are granted, it minimizes itself (`moveTaskToBack(true)`).
- **Floating system overlay (`GliderOverlayManager.kt`)**: Renders a clickable red live timer pill (`● 00:00`) and a non-touch-blocking gliding cursor + caption bubble over **any real Android app**.
- **Real background service (`GliderAgentService.kt`)**: Captures live screen frames via `MediaProjection` (`≤ 1 FPS`), streams `16 kHz` PCM microphone audio via `AudioRecord`, and plays back `24 kHz` PCM voice responses via `AudioTrack`.
- **Real OS control (`GliderAccessibilityService.kt`)**: Injects touch taps, swipe/drag gestures, text input (`ACTION_SET_TEXT`), navigation (`HOME`/`BACK`), and launches installed apps (Camera, Instagram, Chrome, Photos, Settings, etc.).
- **Direct Gemini 4 Live client (`GeminiLiveClient.kt`)**: Connects to `gemini-4-live` via OkHttp WebSocket (`v1beta BidiGenerateContent`) with real function-calling tools.

## Get the Android APK from GitHub

1. Push/sync this repository to GitHub.
2. Optionally, in your GitHub repository go to **Settings → Secrets and variables → Actions** and add a secret named **`GEMINI_API_KEY`** (you can also enter or update your Gemini API key directly inside the app under **API Key** without rebuilding the APK).
3. Open the **Actions** tab and run **Build Glider Android APK**.
4. Download the **`glider-android-apk`** artifact and install `app-debug.apk` on your Android 8.0+ phone.

See [`android-app/README.md`](android-app/README.md) for local Android Studio instructions.
