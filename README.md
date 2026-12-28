# VoxPilot — Voice AI Agent for Android

**VoxPilot** is a native Android (Kotlin + Jetpack Compose + Accessibility Service) voice AI agent that can open **any installed app** and execute voice commands across your entire phone.

## Key Features

- **Hybrid Brain (Offline + Gemini AI)**
  - **Instant offline commands** (zero API cost, zero latency): flashlight, volume, brightness, Do Not Disturb, battery status, alarms, timers, media playback, calls, SMS, WhatsApp drafts, Google/YouTube search, global Back/Home/Recents/Notifications/Quick Settings/Screenshot/Lock, tap/scroll/type on screen, and opening **every installed app** (with fuzzy matching & aliases like `yt`, `wa`, `insta`, `gpay`).
  - **Autonomous Gemini AI loop** (`gemini-helium` default, or `gemini-3.5-flash-lite` / `gemini-4-neon` via the Interactions API v1): for multi-step or natural-language tasks, VoxPilot observes the active screen UI via Accessibility Service, plans the next action step by step, taps/types/scrolls inside apps, and confirms completion by voice.
- **Floating Overlay Bubble**: draggable glowing mic bubble that stays over **any app** — tap to speak, long-press to stop/open VoxPilot, drag to snap to either screen edge.
- **Safety Confirmation**: asks before placing phone calls, sending SMS, or sending WhatsApp messages (configurable in Settings).
- **Encrypted API Key Storage**: Gemini API key is encrypted on-device with Android Keystore AES-256-GCM.
- **Multi-language Speech Recognition & TTS**: English (India / US), Hindi, Bengali, Tamil, Telugu, and Marathi.

## Setup on Your Android Phone

1. Build & install the debug APK:
   ```bash
   gradle testDebugUnitTest assembleDebug
   adb install app/build/outputs/apk/debug/app-debug.apk
   ```
2. Open **VoxPilot → Setup** tab and grant:
   - **Microphone** (required)
   - **Accessibility Service** → *VoxPilot Voice Agent* (required to tap/type/scroll inside any app)
   - **Floating Overlay Bubble** (required for the bubble over other apps)
   - Optional: Phone Calls & Contacts, Send SMS, Modify System Settings (brightness), Do Not Disturb, Notifications.
3. Toggle **Bubble** on the Agent tab to show the draggable mic bubble over every app.
4. *(Optional, for complex multi-step AI tasks)* Open **Settings**, paste a Gemini API key from Google AI Studio, and tap **Save Key → Test Key**.

## Architecture

- `app/src/main/java/com/deep509/voxpilot/services/VoxAccessibilityService.kt` — universal screen reading, node tapping, coordinate gestures, typing, scrolling, and global actions.
- `app/src/main/java/com/deep509/voxpilot/services/FloatingBubbleService.kt` — foreground overlay service with draggable snap-to-edge mic orb & live status pill.
- `app/src/main/java/com/deep509/voxpilot/services/VoiceEngine.kt` — Android `SpeechRecognizer` + `TextToSpeech` wrapper.
- `app/src/main/java/com/deep509/voxpilot/core/OfflineIntentRouter.kt` — deterministic fast local voice parser.
- `app/src/main/java/com/deep509/voxpilot/core/GeminiClient.kt` — OkHttp client for Gemini Interactions API (`POST /v1/interactions`) with structured JSON schema output.
- `app/src/main/java/com/deep509/voxpilot/core/AgentOrchestrator.kt` — central coordinator running the offline-first router, multi-step AI loop, confirmations, and TTS replies.
- `app/src/main/java/com/deep509/voxpilot/core/DeviceController.kt` — executes device settings, intents, contacts, calls, SMS, WhatsApp, alarms, timers, and Accessibility actions.
- `app/src/main/java/com/deep509/voxpilot/core/AppCatalog.kt` — discovers every launchable app and fuzzy-matches spoken names/aliases.

## Build Requirements

- Android Studio / JDK 17+ / Gradle 8.8+ / Android SDK 35
- Minimum Android version: Android 8.0 (API 26)
- Target Android version: Android 15 (API 35)
- *Note: iOS does not allow third-party apps to read or control other apps system-wide, so full voice automation is built natively for Android.*
