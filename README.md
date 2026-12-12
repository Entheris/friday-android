# FRIDAY — Personal Pocket AI Assistant (Android & iOS)

FRIDAY is a minimalist, privacy-first, clean-room personal pocket AI assistant featuring the **Living Neural Core HUD**, **ElevenLabs Neural Voice**, **live real-time Valorant ongoing scores & maps**, **Bacolod / global live weather**, **ultra-fast Spotify launch**, **relative-date notes**, and **BYOK Gemini / OpenAI / Offline local tools** — now available across **Android** and **iOS**.

---

## Downloads (Android & iOS)

| Platform | Download / Launch Link | Requirements & Install Notes |
| :--- | :--- | :--- |
| **Android (`.apk`)** | **[Download FRIDAY for Android (`app-debug.apk`)](https://github.com/Entheris/friday-android/releases/latest/download/app-debug.apk)** | **Android 8.0+ (API 26+)** · Direct sideload on any Android phone · Zero Google Play Services required ([Latest CI Builds](https://github.com/Entheris/friday-android/actions/workflows/android-ci.yml)) |
| **iOS Instant Web App (1-Tap)** | **[Launch FRIDAY for iPhone (Safari PWA)](https://entheris.github.io/friday-android/)** | **Any iPhone / iPad (Zero Install)** · Open in Safari → **Share ⬆** → **Add to Home Screen** for full-screen FRIDAY immediately |
| **iOS Native App (`.ipa`)** | **[Download FRIDAY for iOS (`FRIDAY-iOS.ipa`)](https://github.com/Entheris/friday-android/releases/latest/download/FRIDAY-iOS.ipa)** | **iOS 16.0+ SwiftUI Native App** · Install via **SideStore / AltStore / Sideloadly / Xcode** (free Apple ID) · See **[iOS Install Guide](docs/IOS_INSTALL.md)** ([Latest macOS CI Builds](https://github.com/Entheris/friday-android/actions/workflows/ios-ci.yml)) |

> All releases (including older versions) are listed on the **[GitHub Releases page](https://github.com/Entheris/friday-android/releases)**.

---

## Multi-Platform Architecture

| Platform / Module | Responsibility |
| :--- | :--- |
| **Android `:app`** | Minimalist Cyber Violet Living Neural Core HUD (5 themes), emerald-cyan 11-bar voice dock, discreet Chat History switcher, Live Briefing, Control Center, Quick Settings Tile, Home Widget, Digital Assistant (`ACTION_ASSIST`), and Android device actions |
| **Android `:core-*` & `:feature-*`** | `DeviceCapabilities`, AES-256-GCM `AndroidKeyStoreCryptoBox`, SQLite `EventStore`, `LocalIntentParser`, `FridayBrain` (Gemini `thinkingBudget=0` + OpenAI-compatible + Offline), ElevenLabs Neural Speech + continuous on-device Google SODA `"Hey FRIDAY"` wake word + content-invariant Owner Voice Lock, `MediaProjection` vision, notification summary, and live Open-Meteo / VLR.gg / Riot / Kworb Spotify / GamerPower / PH News integrations |
| **iOS `ios/FridayCore` (Swift Package)** | Pure-Swift cross-platform core with `LocalIntentParser`, `RelativeDateResolver`, `SafeMathEvaluator`, `WakeWordMatcher`, `FridayLiveIntegrations` (live Valorant ongoing scores + active map enrichment, Open-Meteo weather, Kworb Spotify Top 200 resolver, GamerPower free drops, Google News PH), `FridayBrain`, `ElevenLabsClient`, and XCTest suite |
| **iOS `ios/FridayIOS` (SwiftUI App)** | Native **iOS 16+** SwiftUI app with Living Neural Core Canvas, iOS Keychain encrypted BYOK vault, `AVAudioEngine` + `SFSpeechRecognizer` voice & foreground `"Hey FRIDAY"` wake capture, synthesized 2-note wake chime, `AVAudioPlayer` ElevenLabs neural playback, Chat History, Live Briefing, and Control Center (`project.yml` via XcodeGen) |
| **iOS Instant Web App (`web-ios/`)** | Zero-install full-screen iPhone Safari PWA hosted on GitHub Pages with offline Service Worker shell, Canvas Living Neural Core, 5 themes, CORS-verified live Weather / Valorant / GamerPower / Wikipedia tools, Spotify links, ElevenLabs neural voice, and BYOK Gemini/OpenAI |

---

## Compatibility & Graceful Fallbacks

- **Android:** Minimum **Android 8.0 Oreo (API 26)**, Compile/Target **Android 16 (API 36)**, tested on real **Samsung Galaxy S24 (`SM-S921B`, Android 17 / API 37)**. All hardware capabilities (`microphone`, `camera`, `camera.flash`, `telephony`) are dynamically checked with graceful fallbacks.
- **iOS:** Native `.ipa` targets **iOS 16.0+** (built & unit-tested via Xcode on GitHub Actions `macos-15`). The Safari Web App works immediately on any modern iPhone/iPad without sideloading. See **[docs/IOS_INSTALL.md](docs/IOS_INSTALL.md)** for full iOS setup & feature parity notes.

## Privacy & Security

- **Zero embedded API keys:** API keys and OAuth tokens are never committed to this repository or bundled into APKs/IPAs/PWA files. Enter your own keys in **Settings / Control Center**, where they are encrypted on-device (**Android Keystore AES-256-GCM** on Android, **iOS Keychain** on iOS Native, or local browser storage on iOS PWA).
- **Point-of-use permissions:** Microphone, Speech Recognition, Camera, Notification Access, and Screen Capture are requested only when you tap or enable that feature.
- **Explicit confirmation gates:** Consequential Android actions (SMS/call/email drafts, memory wipe, custom webhooks) require explicit confirmation before executing.

---

## Building Locally

### Android (JDK 17 + Android SDK 36)
```bash
# Run unit tests across all Android modules
./gradlew test testDebugUnitTest

# Build debug APK (output: app/build/outputs/apk/debug/app-debug.apk)
./gradlew :app:assembleDebug
```

### iOS (macOS + Xcode 16 + XcodeGen)
```bash
# Run FridayCore Swift unit tests
cd ios/FridayCore && swift test

# Generate Xcode project & open in Xcode
cd .. && brew install xcodegen && xcodegen generate && open FridayIOS.xcodeproj
```

## CI / Automated Builds
- **Android CI** (`.github/workflows/android-ci.yml`): Runs all Kotlin/JUnit unit tests, builds `app-debug.apk`, uploads the `friday-debug-apk` artifact, and attaches `app-debug.apk` to `v*` GitHub Releases.
- **iOS CI** (`.github/workflows/ios-ci.yml`): Runs `swift test` on `macos-15`, compiles the unsigned native SwiftUI iOS app, packages `FRIDAY-iOS.ipa`, uploads `friday-ios-ipa`, and attaches `FRIDAY-iOS.ipa` to `v*` GitHub Releases.
- **iOS Web App Deploy** (`.github/workflows/deploy-ios-pwa.yml`): Automatically deploys `web-ios/` to GitHub Pages at `https://entheris.github.io/friday-android/`.

## Device Testing & Documentation
- Android real-phone verification & OEM notes: **[docs/DEVICE_TESTING.md](docs/DEVICE_TESTING.md)**
- iPhone Safari Web App & `.ipa` sideload instructions: **[docs/IOS_INSTALL.md](docs/IOS_INSTALL.md)**
- Full version history & verified benchmarks: **[CHANGELOG.md](CHANGELOG.md)**
