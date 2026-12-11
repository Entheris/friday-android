# Changelog

All notable changes, verified test status, and known limitations for FRIDAY are tracked honestly here. No feature is labeled "working on real hardware" until exercised on an actual Android device.

## [1.2.2-alpha.1] — Live-Verified 503/Timeout Auto-Failover & HenrikDev Valorant Fix

### Fixed (Verified Against Live Galaxy S24 API Logs)
- **Automatic Gemini Flash Failover on `503`, `429`, `404`, & Timeouts:** Live Galaxy S24 testing revealed `gemini-4-hydrogen` experiencing transient `503` high-demand errors and >45s timeouts. `GeminiReasoningEngine` now uses a 24s initial timeout and automatically fails over across fast, available Flash / Flash-Lite models (`gemini-2.5-flash`, `gemini-3.8-flash`, `gemini-3.1-flash-lite`, `gemini-2.5-flash-lite`), prioritizing Flash models first.
- **HenrikDev Valorant API Normalization:** Auto-normalizes `https://henrikdev.xyz` to `https://api.henrikdev.xyz/valorant/v1/esports/schedule`, uses HenrikDev's raw `Authorization: <key>` header, and parses `data[].match.teams[]` schedules cleanly.
- **Settings Auto-Repair:** Automatically repairs legacy `"gemini-4-hydrogen"` default to `"gemini-2.5-flash"` and repairs partial/invalid OpenAI base URLs without touching saved API keys.

## [1.2.1-alpha.1] — Critical Gemini & Multi-LLM API Stability Fixes

### Fixed
- **Gemini `HTTP 400 INVALID_ARGUMENT` on every request with tools:** Fixed `ToolRegistry.toGeminiFunctionDeclarations()` emitting `"parameters": {"type":"OBJECT","properties":{}}` for parameterless tools (`device_status`, `list_notes`, `wipe_memory`, `world_monitor`, `list_notifications`). Gemini REST API strictly requires omitting `parameters` for parameterless functions.
- **Gemini 3/4 multi-step tool calling `thoughtSignature` rejection (`HTTP 400`):** Preserved exact raw model response `parts` (including `thoughtSignature`) across tool-call replay rounds in `GeminiReasoningEngine` & `FridayBrain`.
- **Conversation history alternation & error pollution (`HTTP 400`):** Filtered error bubbles out of LLM history and enforced strict `user` ↔ `model` turn alternation before appending each new turn.
- **Model selection errors (`HTTP 404` & incompatible models):**
  - Filtered `listAvailableModels()` to exclude non-chat / incompatible entries (`embedding`, `imagen`, `veo`, `tts`, `-image`, `-live`, `gemma`, `computer-use`, deprecated `1.0`/`1.5`), ranking newest chat+tool-capable models first.
  - Added automatic `404` fallback in `GeminiReasoningEngine`: discovers an active chat model supported by your exact API key, switches cleanly, and retries.
  - Added automatic fallback to plain chat mode if a model rejects `system_instruction` or `tools`.
  - Auto-fetches available models immediately when saving an API key, and added 1-tap **OpenAI / OpenRouter / Groq / Local Ollama** presets.
- **Diagnostics & Logging:** Mirrored `DiagnosticStore` events to Android `Logcat` (`FRIDAY/<tag>`) and added a one-tap **Copy Logs** button in Settings.

## [1.2.0-alpha.1] — Minimalist Stark-Inspired UI & Carbon/Warm-Amber Colorway

### Redesigned UI
- **New Colorway:** Replaced generic cyan/navy debug styling with a modernized minimalist OLED palette: **Deep Carbon Graphite (`#070709` / `#141419`) + Luminous Warm Stark Amber & Champagne Gold (`#F5A524` / `#FDE68A`)**.
- **Decluttered Flagship Home Screen:**
  - Removed the 5-tab bottom navigation bar, debug provider banners (`GEMINI (KEY NOT SET...)`), instruction nag text, and boxed suggestion panels.
  - Ultra-clean top bar with tracked `FRIDAY` wordmark, optional quiet Voice Lock icon, and two circular ghost icons (**Briefing** and **Settings**).
  - Redesigned `FridayVisualizer` with sculpted champagne-gold filaments, whisper-thin orbital ring, and animated thinking arc.
  - Single floating dark-glass bottom pill composer with `+` vision menu (**Screen Vision**, **Camera**, **Briefing**) and dynamic Mic/Send button that glides cleanly above the keyboard.
  - Clean borderless editorial assistant replies (with optional subtle `N actions ▾` trace disclosure instead of verbose debug chips).
- **Unified Secondary Surfaces:** Clean full-screen **Briefing** view (hero Bacolod City weather + tap-to-change any city + editorial Philippines & Asia headlines) and unified **Settings** Control Center (`Voice & AI`, `Memory`, `Tools`).

## [1.1.1-alpha.1] — Bacolod City Weather & Philippines-Focused News

### Implemented & Verified
- **Weather City Default & Picker:** Default weather city updated to **Bacolod City** (verified against Open-Meteo geocoding -> `Bacolod City, Western Visayas, Philippines`), with an inline **Weather City** input + preset chips (`Bacolod City`, `Manila`, `Cebu City`, `Iloilo City`, `Davao City`, `Tokyo`, or any city typed or spoken) directly on the Monitor screen and automatic `" City"` geocoding fallback.
- **Philippines-Focused News Feeds:** Updated default RSS feeds to live-verified Philippine outlets (**GMA News**, **Inquirer**, **Rappler**, **Philstar**) plus **BBC Asia** for regional/global context, with `Philippines` / `Asia & World` category tagging and one-tap filter chips in the Monitor HUD.
- **Voice & Chat Routing:** `LocalIntentParser` now also matches `"philippines news"`, `"ph news"`, and `"balita"`.

## [1.1.0-alpha.1] — Owner Voice Lock ("Your Voice Only")

### Implemented & Unit-Tested
- **On-Device Acoustic Speaker Verification (`:core-voice`):**
  - `SpeakerVoiceprintExtractor`: pure-Kotlin 512-pt FFT + 26-band Mel filterbank + 12-coeff MFCC mean/std + autocorrelation pitch (`F0`) + spectral centroid (`28`-dim L2-normalized embedding), running 100% on-device with zero cloud enrollment upload.
  - `OwnerVoiceprintStore`: encrypts enrolled owner voiceprint embeddings locally using **Android Keystore AES-256-GCM** (`CryptoBox`).
  - `VoiceUtteranceRecorder`: direct `AudioRecord` PCM capture with live HUD amplitude stream, VAD auto-end-of-speech, and RAM-only RIFF `audio/wav` encoding.
- **End-to-End Voice Lock Gating (`:core-brain`, `:core-voice`, `:app`):**
  - **With Gemini API configured:** Tapping the orb records the full spoken command once, verifies the exact spoken audio locally against your enrolled voiceprint, rejects non-owner voices locally (zero audio uploaded, zero tools run), and sends verified owner speech directly to Gemini as inline `audio/wav`.
  - **Without Gemini (Offline / OpenAI-compatible):** Runs a local 2.2s owner voice verification gate before unlocking `SpeechRecognizer`.
  - **Wake Word + Voice Lock:** `WakeWordEngine` checks both the wake-word contour and the owner voiceprint when Owner Voice Lock is enabled.
  - **UI & Live Testing Tools:** Emerald `VOICE LOCK` badge on the HUD + dedicated **Owner Voice Lock** card in Settings with 3-prompt guided enrollment, **Relaxed / Balanced / Strict** strictness selector, live **Test Voice** similarity score + pitch Hz readout, one-tap **Wipe Voiceprint**, and honest acoustic security disclosure.

### Honest Limitations (Pending Live Multi-Speaker Hardware Testing)
- Acoustic MFCC + pitch verification strongly filters out other speakers in the room, but is **not** a cryptographic anti-replay biometric (a clear recording of your voice, very similar voices, or loud background noise/hoarseness can cause false accepts or false rejects).
- Typed text input remains available as an accessible fallback, and consequential actions always keep `SecurityPolicy` confirmation dialogs.

## [1.0.0-alpha.1] — Initial Clean-Room Rebuild

### Implemented (Code + Automated Unit Tests)
- **Modular 9-module Android Studio project** (`minSdk = 26`, `compileSdk = 36`, `targetSdk = 36`, AGP `8.10.1`, Gradle `8.13`, Kotlin `2.1.20`, Jetpack Compose).
- **AI Reasoning (`:core-brain`)**:
  - `FridayBrain` multi-step tool orchestrator with time-of-day awareness, local memory context, visual attachment routing, and honest unconfigured/error handling (no canned chatbot replies).
  - `GeminiReasoningEngine` (primary recommended: direct HTTPS REST client with multimodal JPEG vision, native function calling, model discovery, and connection test — zero Play Services required).
  - `OpenAiCompatibleReasoningEngine` (supports OpenAI, OpenRouter, Groq, LM Studio, and local LAN Ollama).
  - `OfflineLocalReasoningEngine` (honest offline mode).
- **Encrypted Local Memory (`:core-memory`)**:
  - `AndroidKeyStoreCryptoBox` & `SoftwareAesGcmCryptoBox` (AES-256-GCM with randomized IVs).
  - `EncryptedPrefsSecretVault` for API keys/tokens.
  - `SqliteEventStore` storing encrypted conversations, memory facts, notes/tasks, and custom webhooks with inspect/search/export/delete-one/wipe-all.
- **Tools & Safety (`:core-tools`, `:app`)**:
  - `SecurityPolicy` enforcing hardware capability checks, opt-in gates, and explicit confirmation sheets for consequential tools.
  - `LocalIntentParser` deterministic offline fast-path + `SafeMathEvaluator`.
  - Android device actions: timers, alarms, flashlight, app launcher, clock/battery/network status, calendar draft, confirmation-gated SMS/call/email drafts.
- **Voice & Wake Word (`:core-voice`)**:
  - Capability-checked Android `SpeechRecognizer` + female-preferred `TextToSpeech` voice selector + barge-in + real-time amplitude visualizer feed.
  - On-device acoustic `WakeWordEngine` enrollment and template matching (zero cloud audio).
- **Screen Vision & Camera (`:feature-vision`)**:
  - Lifecycle-hardened `FridayProjectionService` (calls `startForeground` with `FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION` before `getMediaProjection`, enforces single-use consent tokens via `ProjectionStateMachine`, registers `MediaProjection.Callback` before `createVirtualDisplay`, handles row-stride padding, cleans up resources on stop/error).
  - RAM-only `VisualContextRepository` + camera preview snapshot input.
- **Opt-In Notifications (`:feature-notifications`)**:
  - `FridayNotificationListener` + `NotificationRepository` with default authenticator blocklist and automatic OTP/2FA code redaction.
- **Opt-In Integrations (`:feature-integrations`)**:
  - Open-Meteo Weather (no key), World Monitor RSS briefing feeds (no key), Wikipedia/HTTPS Web lookup, Twitch Helix (BYOK), Valorant Esports (user-configured endpoint), and Custom Webhook ("Do Anything") bridge.
- **Obsidian/Cyan HUD UI & System Entry Points (`:app`)**:
  - Glowing 5-bar cyan audio visualizer, collapsible live telemetry drawer, World Monitor screen, Memory Vault, Tools Hub, Settings & Diagnostics log exporter, Quick Settings Tile, lightweight Home Widget, and `ACTION_ASSIST` hook.

### Verified on Real Hardware
- **Device:** Samsung Galaxy S24 (`SM-S921B`, `arm64-v8a`, `1080x2340`, **Android 17 / API 37**)
- **Exercised & Verified Working (`0` crashes in `adb logcat`):**
  - Streamed APK install (`com.friday.assistant.debug`, `1.0.0-alpha.1-debug`, `minSdk=26`, `targetSdk=36`) and cold launch (`935ms`).
  - Edge-to-edge HUD rendering, 5-bar glowing cyan visualizer animation (`IDLE` and active `SPEAKING` reticle), and IME keyboard inset behavior (caught and fixed an Android 17 edge-to-edge IME overlap bug via `consumeWindowInsets + imePadding`, then re-verified on device).
  - Offline local tool execution (`calculate`) with expandable tool trace badge.
  - Encrypted local persistence (`AndroidKeyStoreCryptoBox` AES-256-GCM + `SqliteEventStore`) surviving app reinstall and cold restart (`MemoryVaultScreen`).
  - Android `TextToSpeech` initialization (`52` system voices detected) and live spoken playback.
  - Runtime `DeviceCapabilitiesProbe` accuracy (`Microphone`, `SpeechRecognizer`, `TTS`, `Camera`, `Flashlight`, `Telephony`, `Android 14+ Single-Use Projection Guard`, and Samsung OEM background advisory).
  - All 5 navigation surfaces (`HUD`, `World Monitor`, `Memory`, `Tools`, `Settings & Diagnostics`).

### Pending Interactive Device Verification (Requires User Consent / Credentials)
- Live `MediaProjection` screen-capture session on Android 17 (requires interactive system consent dialog tap; test protocol in `docs/DEVICE_TESTING.md`).
- Live microphone `SpeechRecognizer` dictation & on-device wake-word enrollment accuracy.
- Camera vision snapshot + Gemini/OpenAI multimodal analysis (requires user API key in Settings).
- Opt-in `FridayNotificationListener` live OTP redaction (requires enabling Android Notification Access).
- Opt-in World Monitor RSS + Open-Meteo Weather live fetch, Twitch Helix, Valorant Esports, and Custom Webhooks.
- Quick Settings Tile (`FridayQuickSettingsTile`) and Home Screen Widget (`FridayWidgetProvider`).
- Older Android hardware check (e.g., Android 8–12 phone or de-Googled ROM without Google Speech Services).
