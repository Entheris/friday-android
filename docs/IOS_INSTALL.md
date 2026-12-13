# Installing FRIDAY on iPhone & iPad (iOS)

FRIDAY offers **two iOS options** in this repository so any iPhone user can run FRIDAY immediately — whether they want zero-install 1-tap access or a native SwiftUI iOS app (`.ipa`).

---

## Option 1 — 1-Tap iPhone Safari Web App (Instant, Zero Install)

Best for **most iPhone users** — no computer, no sideloading, and no 7-day re-signing required.

1. Open **[https://entheris.github.io/friday-android/](https://entheris.github.io/friday-android/)** in **Safari** on your iPhone.
2. Tap the **Share** button (square with upward arrow at the bottom of Safari).
3. Scroll down and tap **Add to Home Screen** → **Add**.
4. Launch **FRIDAY** from your Home Screen — it runs full-screen with the Cyber Violet Living Neural Core HUD, live Bacolod/global weather, real-time ongoing Valorant scores & maps, Spotify deep links, ElevenLabs neural voice, and BYOK Gemini/OpenAI.

---

## Option 2 — Native SwiftUI iOS App (`FRIDAY-iOS.ipa`)

Best if you want **native iOS SwiftUI performance**, **iOS Keychain hardware encryption**, native `AVAudioEngine` + Apple `SFSpeechRecognizer` voice/wake capture, and `spotify:` app handoff.

- **Direct `.ipa` Download:** [FRIDAY-iOS.ipa (Latest Release)](https://github.com/Entheris/friday-android/releases/latest/download/FRIDAY-iOS.ipa)
- **Minimum iOS Version:** **iOS 16.0+** (iPhone 8 / SE 2nd Gen and newer, plus iPadOS 16+)

> **Why can't iPhone open a `.ipa` directly from Safari like an Android `.apk`?**
> Apple blocks direct unsigned `.ipa` installs from mobile browsers. The `FRIDAY-iOS.ipa` built automatically by GitHub Actions (`macos-15`) is **unsigned** so anyone can sign and install it for free with their own Apple ID (no \$99 Apple Developer account required) using any standard iOS sideload tool below:

### Method A: SideStore (Recommended — refreshes wirelessly on-device)
1. Set up [SideStore](https://sidestore.io) once on your iPhone.
2. Download **[FRIDAY-iOS.ipa](https://github.com/Entheris/friday-android/releases/latest/download/FRIDAY-iOS.ipa)** in Safari to your iPhone's **Files** app.
3. Open SideStore → **My Apps** → **`+`** → pick `FRIDAY-iOS.ipa`.
4. Trust your Apple ID certificate in **Settings → General → VPN & Device Management**.

### Method B: AltStore or Sideloadly (Mac or Windows PC)
1. Download **[FRIDAY-iOS.ipa](https://github.com/Entheris/friday-android/releases/latest/download/FRIDAY-iOS.ipa)** on your PC or Mac.
2. Install [AltStore](https://altstore.io) or [Sideloadly](https://sideloadly.io), connect your iPhone over USB/Wi-Fi, and drop `FRIDAY-iOS.ipa` in to sign with your free Apple ID.
3. On your iPhone, go to **Settings → General → VPN & Device Management** → trust your developer profile, and open **FRIDAY**.

### Method C: Build Directly From Source in Xcode (Mac)
```bash
git clone https://github.com/Entheris/friday-android.git
cd friday-android/ios
brew install xcodegen
xcodegen generate
open FridayIOS.xcodeproj
```
Select your iPhone in Xcode, pick your free Personal Team under **Signing & Capabilities**, and press **Run (`⌘R`)**.

---

## Feature Parity Across Platforms

| Capability | Android (`.apk`) | iOS Native (`.ipa`) | iOS Safari Web App (PWA) |
| :--- | :--- | :--- | :--- |
| **Living Neural Core HUD & 5 Themes** | Yes | Yes | Yes |
| **BYOK Gemini / OpenAI / Offline Local** | Yes (Android Keystore) | Yes (iOS Keychain) | Yes (Local Browser Storage) |
| **ElevenLabs Neural Voice + Fallback TTS** | Yes | Yes (`AVAudioPlayer` + Apple Speech) | Yes (Web Audio + Apple Speech) |
| **Live Ongoing Valorant Scores & Active Map** | Yes (15s live refresh) | Yes (`vlrggapi` + `vlr.orlandomm.net`) | Yes (`vlr.orlandomm.net`) |
| **Live Weather (Bacolod default / any city)** | Yes (Open-Meteo) | Yes (Open-Meteo) | Yes (Open-Meteo) |
| **Free PC Game Drops (GamerPower)** | Yes | Yes | Yes |
| **Spotify Song Launch** | Direct autoplay (`spotify:track:...:play`) | `spotify:track:...:play` + web fallback | `open.spotify.com` search link |
| **Relative-Date Notes & Local Memory Vault** | Yes | Yes | Yes |
| **Chat History Switcher** | Yes | Yes | Yes |
| **Voice Input & Foreground `"Hey FRIDAY"`** | Continuous SODA + Owner Voice Lock | Apple `SFSpeechRecognizer` (foreground) | Web Speech API (browser-dependent) |
| **System-Wide Screen Share / Flashlight / Assistant** | Yes | Not permitted by iOS sandbox | Not permitted by iOS sandbox |

## How iOS App Permissions Work (Spotify, Discord, YouTube & Shortcuts)

Unlike Android, iOS does **not** have a single "Allow access to all apps" toggle. Instead, iPhone grants permissions in three simple ways:

1. **Microphone & Speech Recognition:** Approve the iOS popup the first time you tap the Living Neural Core (or tap **Control Center → Open iPhone Settings → FRIDAY**).
2. **Opening Other Apps (Spotify, Discord, Instagram, YouTube, Maps, etc.):** FRIDAY registers 30+ app URL schemes in `Info.plist`. The first time you say `"Play Multo on Spotify"` or `"Open Discord"` (or tap **Control Center → Test Spotify Handoff**), iOS pops up `"FRIDAY" wants to open "Spotify"` — tap **Open** once and iOS remembers it.
3. **True Hands-Free Automatic Spotify Playback on iPhone (Spotify Connect PKCE):**
   - Apple & Spotify block raw iOS URL links (`spotify:track:...`) from automatically pressing Play without an extra tap.
   - To enable **true automatic Spotify playback** on iOS (requires Spotify Premium):
     1. Create a free app at [developer.spotify.com/dashboard](https://developer.spotify.com/dashboard) and add Redirect URI **`friday://spotify-callback`** (for the native `.ipa`) and/or **`https://entheris.github.io/friday-android/`** (for the Safari Web App).
     2. Copy only the **Client ID** (no Client Secret needed — FRIDAY uses PKCE) into **Control Center → Spotify Automatic Playback (iOS)** and tap **Connect Spotify Account**.
     3. Now `"Play Mr Loverman on Spotify"` searches Spotify's full catalog and automatically starts playback via Spotify Connect!
4. **Anything Else via Apple Shortcuts ("Do Anything on iPhone"):** Apple's sandbox prevents any third-party app from directly toggling iOS alarms, flashlight, Wi-Fi, or background playback controls — so FRIDAY supports **`Run shortcut <Shortcut Name>`** (`shortcuts://run-shortcut?name=...`). Create any shortcut in Apple's built-in **Shortcuts** app (for example, auto-playing a Spotify playlist or toggling Focus Mode) and FRIDAY can trigger it by voice or chat.

## Privacy Note
Zero API keys are embedded in any Android APK, iOS IPA, or Web App bundle. Paste your own Gemini, OpenAI-compatible, or ElevenLabs keys inside **Control Center / Settings** — they stay strictly on your device.
