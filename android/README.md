# PureClip Android (Kotlin + Jetpack Compose)

A minimal, single-screen Android app for downloading public TikTok and Instagram videos in Full HD (1080p) without watermarks directly to the device Gallery (`Movies/PureClip`).

## Requirements
- Android Studio Ladybug / Meerkat or newer
- Android SDK 35 (`compileSdk = 35`, `minSdk = 26`)
- JDK 17

## Setup in Android Studio
1. Open the `android/` directory in Android Studio (`File -> Open`).
2. Update `BACKEND_BASE_URL` in `app/build.gradle.kts` to point to your deployed PureClip extraction server URL (for local Android Emulator testing against `localhost:3000`, use `http://10.0.2.2:3000`).
3. Sync Gradle and run on an emulator or physical Android device.

## Features
- **Single-Screen Material 3 UI**: URL input, one-tap Paste from clipboard, and primary Download button.
- **Share Sheet Integration**: Share any video directly from TikTok or Instagram into PureClip via `ACTION_SEND`.
- **Real Streaming Progress**: Reads HTTP `Content-Length` and streams bytes via OkHttp into `MediaStore` with real MB progress.
- **Scoped Storage Safety**: Writes atomically using `MediaStore.Video.Media.IS_PENDING` on Android 10+ with zero legacy storage permission prompts.
