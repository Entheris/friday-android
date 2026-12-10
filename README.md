# FRIDAY — Clean-Room Android Pocket AI Assistant

FRIDAY is a modular, privacy-first, clean-room Android AI assistant written from scratch in **Kotlin + Jetpack Compose**, designed to run across a wide range of modern and older Android phones (**Android 8.0 / API 26** through **Android 16/17 / API 36+**) with **zero Google Play Services dependency**.

## Architecture

| Module | Responsibility |
| :--- | :--- |
| `:app` | Obsidian/cyan HUD UI, 5-bar audio-reactive visualizer, World Monitor dashboard, Memory Vault, Tools Hub, Settings & Diagnostics, Quick Settings Tile, Home Widget, Digital Assistant (`ACTION_ASSIST`), and Android device actions |
| `:core-common` | Shared state models, runtime `DeviceCapabilities` feature detector, and secret-redacting `DiagnosticStore` |
| `:core-memory` | `AndroidKeyStoreCryptoBox` (AES-256-GCM), `SecretVault`, and encrypted local SQLite `EventStore` (conversations, memory facts, notes, webhooks) |
| `:core-tools` | `ToolRegistry`, deterministic `LocalIntentParser`, `SafeMathEvaluator`, and `SecurityPolicy` (opt-in gates, hardware capability checks, and mandatory confirmation for consequential actions) |
| `:core-brain` | `FridayBrain` orchestrator with pluggable `GeminiReasoningEngine` (primary recommended), `OpenAiCompatibleReasoningEngine` (OpenAI / OpenRouter / Groq / local Ollama), and honest `OfflineLocalReasoningEngine` |
| `:core-voice` | Capability-checked Android `SpeechRecognizer`, configurable female-preferred `TextToSpeech`, live amplitude stream, barge-in, and on-device acoustic `WakeWordEngine` |
| `:feature-vision` | Lifecycle-hardened `FridayProjectionService` (`foregroundServiceType="mediaProjection"`), single-use consent `ProjectionStateMachine`, and RAM-only `VisualContextRepository` |
| `:feature-notifications` | Opt-in `FridayNotificationListener`, `NotificationRepository`, authenticator blocklist, and automatic OTP/2FA redaction |
| `:feature-integrations` | Opt-in clients: Weather (Open-Meteo, no key), World Monitor RSS feeds (no key), Web/Wikipedia lookup, Twitch Helix (user credentials), Valorant Esports (user endpoint), and Custom Webhook ("Do Anything") bridge |

## Android Compatibility & Graceful Fallbacks

- **Minimum Android Version:** **Android 8.0 Oreo (API 26)**
- **Compile / Target SDK:** **Android 16 (API 36)** (forward-compatible with Android 17 / API 37 resizable layouts and strict RemoteViews limits)
- **No manufacturer or Google-only lock-in:**
  - All hardware features (`microphone`, `camera`, `camera.flash`, `telephony`) are declared `android:required="false"` and checked dynamically via `DeviceCapabilitiesProbe`.
  - If a phone lacks a system `SpeechRecognizer` (e.g., de-Googled / AOSP / Huawei ROMs), typing and all local/AI tools continue working with a clear UI status message.
  - If a phone lacks a `TextToSpeech` engine, FRIDAY operates cleanly in captions-only mode.
  - Android 13+ (`POST_NOTIFICATIONS`) and Android 14+ (`MediaProjection` single-use consent & mandatory `MediaProjection.Callback`) are handled automatically via API-level guards.

## Privacy & Security

- **No embedded API keys:** API keys and OAuth tokens are never compiled into the APK. Enter your own keys in **Settings → AI Provider / Integrations**, where they are encrypted via **Android Keystore AES-256-GCM**.
- **Opt-in external networks:** Weather, World Monitor RSS, Web Research, Twitch, Valorant, Notifications, and Custom Webhooks default to **OFF** until enabled.
- **Point-of-use permissions:** Microphone, Camera, Notification Access, and Screen Capture consent are requested only when you tap or enable that feature.
- **RAM-only visual context:** Screen captures and camera snapshots stay in RAM only and are never saved to disk automatically.
- **Explicit confirmation gates:** Consequential tools (SMS/call/email drafts, full memory wipe, custom webhooks) require explicit approval in a confirmation modal before executing.

## Building Locally

### Prerequisites
- JDK 17 (`JAVA_HOME` pointing to JDK 17)
- Android SDK with `platforms;android-36` and `build-tools;36.0.0`

### Commands
```bash
# Run unit tests across all modules
./gradlew test testDebugUnitTest

# Build debug APK
./gradlew :app:assembleDebug
```
The compiled debug APK is output to:
`app/build/outputs/apk/debug/app-debug.apk`

## CI / GitHub Actions APK Builds
Every push to `main` runs `.github/workflows/android-ci.yml`, executing all unit tests and uploading `friday-debug-apk` as a downloadable workflow artifact. Pushing a `v*` tag automatically publishes a GitHub Release with `app-debug.apk`.

## Real-Device Testing
See [docs/DEVICE_TESTING.md](docs/DEVICE_TESTING.md) for the real-phone verification checklist, `MediaProjection` screen-sharing test protocol, OEM battery notes, and `adb logcat` capture commands.
