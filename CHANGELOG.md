# Changelog

All notable changes, verified test status, and known limitations for FRIDAY are tracked honestly here. No feature is labeled "working on real hardware" until exercised on an actual physical device.

## [1.9.5-alpha.1] — Fix iOS Gemini 404 Retired Model Error (`gemini-2.5-flash`) with Live Model Discovery & Auto-Failover
- **Fixed `HTTP 404: This model models/gemini-2.5-flash is no longer available to new users` across both Native iOS (`.ipa`) and iPhone Safari Web App (`web-ios/`):**
  - Upgraded the default Gemini model from retired `gemini-2.5-flash` to Google's rolling **`gemini-flash-latest`** alias and added automatic on-load migration for existing iOS users who still had `gemini-2.5-flash` saved.
  - Added full **live model discovery (`GET /v1beta/models`) + automatic multi-model failover** on HTTP `404`, `429`, `500`, `503`, and `504` (`FridayBrain.swift` + `web-ios/app.js`). Whenever a saved model returns `404`, FRIDAY automatically discovers the best active Flash model available for the user's own API key, completes the response seamlessly, and persists the working replacement model automatically.
  - Added automatic self-recovery on HTTP `400` if a Gemini 3.x model rejects `thinkingConfig`/`thinkingBudget` or tool declarations, merged consecutive same-role chat history turns to prevent multi-turn `400` errors, and replaced raw JSON error dumps with clean readable error messages.
  - Added a **Gemini Model** dropdown picker and **Load My Gemini Models** button inside Control Center → AI Engine on both Native iOS (`BriefingAndSettingsViews.swift`) and Safari Web App (`web-ios/index.html`, `web-ios/app.js`).
  - Slightly extended Safari Web App voice pause tolerance (`2.2s` → `2.7s`) so mid-sentence thinking pauses don't clip the end of spoken questions.
  - Expanded `FridayCoreTests` to `12` Swift unit tests including a full `URLProtocol` end-to-end simulation of the exact `gemini-2.5-flash` HTTP 404 → live `/v1beta/models` discovery → `gemini-3.5-flash-lite` auto-failover & persistence flow.
- *Note: iOS-only release — Android source code untouched.*

## [1.9.4-alpha.1] — iOS-Only Spotify Autoplay Reliability, Background Wake Retry & Exact Diagnostics
- **Fixed Native iOS Autoplay Freezing When Waking Spotify (`FridayViewModel.swift`, `SpotifyConnectClient.swift`, `FridayBrain.swift`, `BriefingAndSettingsViews.swift`):**
  - Wrapped `wakeSpotifyAndPlay` in `UIApplication.shared.beginBackgroundTask(withName: "FridaySpotifyAutoplay")` so iOS keeps FRIDAY alive while Spotify boots and registers on Spotify Connect, retrying playback with automatic `PUT /v1/me/player` device transfer (and filtering out `is_restricted` devices) until the track starts playing.
  - Fixed a scoring-order bug in `pickBestCandidate` where queries without `"by"` (e.g. `"Isa Lang Arthur Nery"`) hit the partial-title branch (`+45`) instead of the full combined title+artist match (`+110`) and got rejected back to Spotify Search.
  - Switched `/v1/search` to quoted `track:"<title>" artist:"<artist>"` + unquoted fallback, added fast sequential gzipped Kworb PH-first totals lookup, added `"Spotify play <song>"` local fast-path parsing, surfaced exact Spotify HTTP/auth diagnostics in Control Center (zero silent Search drops), and added a 1-tap **Test Autoplay (Isa Lang)** button.
- **Fixed iOS Safari Web App / PWA Spotify PKCE & Wake-to-Play (`web-ios/app.js`, `web-ios/index.html`, `web-ios/styles.css`, `web-ios/sw.js`):**
  - Moved the PKCE `code_verifier` from `sessionStorage` to `localStorage` (with 15-min expiry) and normalized `spotifyRedirectUri()` (stripping `/index.html`, guaranteeing trailing `/`) + skipped caching `?code=` callback URLs in `sw.js` so iPhone Home Screen PWA → Safari Spotify OAuth never loses its verifier.
  - Surfaced exact Spotify OAuth / token-refresh / search / playback HTTP errors (`401`, `403`, `404`, `429`) instead of silently falling back to `open.spotify.com/search/`.
  - Added automatic `PUT /v1/me/player` playback transfer, direct `spotify:track:<id>` **Wake & Auto-Play** + inline **`▶ Play Now`** retry buttons + `visibilitychange` auto-play trigger when waking a sleeping iPhone Spotify app, and a **Test Autoplay** button in Control Center.
- *Note: iOS-only release — Android source code untouched.*

## [1.9.3-alpha.1] — Fix iOS Voice Transcription (en-PH + OPM Vocabulary) & Spotify Exact Song Accuracy
- **Fixed Wrong Spotify Song Matches (e.g. `"Isa Lang by Arthur Nery"` returning `"Alam Ko Na"` by DENȲ):**
  - Replaced single-result raw `q="Isa Lang by Arthur Nery"&limit=1` search (where Spotify treated literal `"by"` as a keyword and blindly returned `items[0]`) with structured `track:<title> artist:<artist>` + `<title> <artist>` queries (`limit=10`) and a strict relevance scorer that verifies title & artist match, penalizes karaoke/cover/sped-up noise, and hard-rejects mismatched artists (`-130`) across both Native iOS (`SpotifyConnectClient.swift`) and the Safari Web App (`web-ios/app.js`).
  - Added automatic Kworb verified-catalog fallback feeding directly into Spotify Connect autoplay if `/v1/search` misses, plus idle-device auto-targeting (`GET /v1/me/player/devices`) on the Safari Web App.
- **Fixed iOS Voice Transcription Mishearing OPM / Filipino Song Titles (e.g. `"Isa Lang by Arthur Nery"` → `"Islam by Apple Music"`):**
  - Switched default iOS Speech Recognition locale from `en-US` to **`en-PH` (English · Philippines / Taglish)** with a Control Center accent picker (`en-PH`, `en-US`, `fil-PH`, `en-GB`, `auto`) across both Native iOS (`VoiceAndWakeManager.swift`) and Safari PWA (`web-ios/app.js`).
  - Injected Apple `SFSpeechAudioBufferRecognitionRequest.contextualStrings` with live pre-warmed PH/Global Top 200 song titles & OPM artists (`Arthur Nery`, `Isa Lang`, `Cup of Joe`, `Multo`, `Dionela`, `BINI`, etc.), enabled Apple cloud dictation for active commands (keeping wake standby on-device), added N-best alternative re-ranking, and fixed Safari `continuous = false` chunk duplication.
  - Expanded `FridayCoreTests` to `10` Swift unit tests including an exact regression test for `"Isa Lang by Arthur Nery"` vs `"Alam Ko Na"` by `DENȲ`.

## [1.9.2-alpha.1] — iOS Spotify True Autoplay (Official PKCE Spotify Connect) & 25,000-Track Fuzzy Resolver
- **Official Spotify PKCE Autoplay on iOS (`SpotifyConnectClient.swift`, `SpotifyAuthSession.swift`, `FridayBrain.swift`, `FridayViewModel.swift`, `BriefingAndSettingsViews.swift`, `web-ios/app.js`):**
  - Because Apple & Spotify block raw iOS URL schemes from pressing Play automatically without a tap, added official **Spotify Web API PKCE** (`ASWebAuthenticationSession` on Native iOS using `friday://spotify-callback`, plus Web Crypto PKCE on Safari PWA) with zero Client Secret required.
  - Once linked in **Control Center → Spotify Automatic Playback (iOS)**, FRIDAY searches Spotify's entire 100M+ catalog via `/v1/search` and calls **`PUT /v1/me/player/play`** to start playing tracks automatically hands-free (with automatic wake-and-retry if Spotify on iPhone was asleep).
- **Fixed Zero-Setup Song Matching Falling Back to Spotify Search (`LiveIntegrations.swift`):**
  - Added collapsed-space fuzzy track matching (so `"Mr lover man"` cleanly matches `"Mr Loverman"` / `"Mr. Loverman"`), Kworb PH + Global 25,000-track historical totals catalog fallback, fixed Safari User-Agent + URL-unescape for DDG Lite, and official iTunes Search exact track resolution for `"Play <song> on Apple Music"`.
  - Expanded `FridayCoreTests` to `9` Swift unit tests (including RFC 7636 PKCE SHA-256 verification and fuzzy collapsed-space track matching).

## [1.9.1-alpha.1] — New Cyber Pink HUD Variant (Android, Native iOS & iOS Safari Web App)
- **Added `Cyber Pink` (Velvet Plum & Neon Rose) HUD Theme across all platforms:**
  - OLED midnight plum-obsidian backdrop (`#0A040A`–`#1A0A1E`), luminous neon rose primary (`#F472B6`), electric orchid secondary (`#E879F9`), sakura pearl highlights (`#FCE7F3`), frosted rose-glass cards, and matching Living Neural Core plasma filaments across Android (`ThemePreset.CYBER_PINK`), Native SwiftUI iOS (`FridayThemePreset.cyberPink`), and iPhone Safari Web App (`cyberPink`).

## [1.9.0-alpha.1] — Permission-Gated Local Weather on Open (Android, Native iOS & iOS Safari Web App)

### Automatic Current-Location Weather on Launch (Strictly Opt-In / Permission-Gated)
- **Android (`DeviceLocationProvider.kt`, `OpenMeteoWeatherClient.kt`, `FridayAppContainer.kt`, `FridayViewModel.kt`, `MainActivity.kt`, `HudScreen.kt`, `SettingsDiagnosticsScreen.kt`):**
  - Added pure Android-framework `DeviceLocationProvider` (zero Google Play Services dependency, API 26–37) using low-power `ACCESS_COARSE_LOCATION` (`getLastKnownLocation` + single-shot 6s fix) and on-device `Geocoder` with BigDataCloud reverse-geocode fallback.
  - Politely requests coarse location once on launch; if granted, the opening HUD greeting, top glance weather pill (`<City> · XX°`), and `"What's the weather?"` automatically display the user's real city. If denied or toggled off in Settings, cleanly falls back to `defaultCity` without nagging.
- **Native SwiftUI iOS (`LocationWeatherManager.swift`, `FridayViewModel.swift`, `HudView.swift`, `BriefingAndSettingsViews.swift`, `Info.plist`, `FridayCore`):**
  - Added single-shot `CoreLocation` (`kCLLocationAccuracyKilometer`, `NSLocationWhenInUseUsageDescription`, `CLGeocoder` + BigDataCloud fallback) with a Control Center toggle & live permission status. Automatically updates the opening greeting, top weather pill, and weather tool to the user's real city when granted, or falls back smoothly to `defaultCity` when denied.
  - Expanded `FridayCoreTests` to `8` Swift unit tests (including backward-compatible settings decoding & detected-city greeting verification).
- **iOS Safari Web App / PWA (`web-ios/app.js`, `web-ios/index.html`, `web-ios/sw.js`):**
  - Uses `navigator.geolocation.getCurrentPosition` (coarse, 6s timeout, 10-min cache) + CORS-verified BigDataCloud reverse geocoding + Open-Meteo coordinates forecast on launch when permitted, with a Control Center toggle and automatic fallback to `defaultCity` if denied.

## [1.8.9-alpha.1] — Real iPhone 13 Fixes: ElevenLabs MP3 Playback, Sideloadly Keychain Vault Fallback, iOS Spotify URI & 32-App / Apple Shortcuts Launcher

### Real-Device iOS Fixes (Reported on iPhone 13)
- **Fixed ElevenLabs Neural Voice Playback on iPhone (`VoiceAndWakeManager.swift`, `FridayBrain.swift`, `BriefingAndSettingsViews.swift`):**
  - Switched iOS MP3 playback from raw `AVAudioPlayer(data:)` (which can fail on iOS hardware with container-hint errors) to writing a temporary `.mp3` file + `AVAudioPlayer(contentsOf:fileTypeHint: AVFileType.mp3.rawValue)` with explicit `.playback` audio session and `play()` verification.
  - Added automatic `KeychainSecretVault` fallback to app-sandboxed file-protected storage (`completeFileProtectionUntilFirstUserAuthentication`, excluded from iCloud backup) whenever Sideloadly/AltStore free Apple ID installs return `errSecMissingEntitlement (-34018)`, plus automatic key saving on closing Control Center (`onDisappear`) and live status diagnostics (`Playing ElevenLabs (Alice · XX KB)` or exact HTTP error).
  - Fixed stuck `"SPEAKING"` HUD state by wiring `VoiceAndWakeManager.onSpeakingFinished` back to `FridayViewModel`, and fixed `AVAudioSession` handoff before active voice recording.
- **Fixed iOS Spotify URI & Added 32-App Launcher + Apple Shortcuts Bridge (`FridayBrain.swift`, `ParsersAndUtilities.swift`, `Info.plist`, `BriefingAndSettingsViews.swift`):**
  - Replaced Android-only `spotify:track:<id>:play` with iOS-native `spotify:track:<id>` + Universal Link fallback (`https://open.spotify.com/track/<id>`).
  - Added **`open_app`** (32 registered iOS URL schemes including Spotify, Apple Music, YouTube, Discord, Instagram, Messenger, WhatsApp, Telegram, Gmail, Maps, Twitch, Netflix, Notes, Calendar, Clock, Shortcuts) and **`run_shortcut`** (`shortcuts://run-shortcut?name=...`) plus 1-tap **Open iPhone Settings → FRIDAY** and **Test Spotify Handoff** buttons inside Control Center.
  - Added `valorant_esports` and `gaming_community` deterministic 0ms local fast-paths to iOS `LocalIntentParser` and expanded `FridayCoreTests` to `7` Swift unit tests.

## [1.8.8-alpha.1] — Full iOS Support: Native SwiftUI iOS App (`.ipa`), 1-Tap iPhone Safari Web App (PWA) & Separate Repository Download Links

### Native SwiftUI iOS 16+ App (`ios/FridayCore`, `ios/FridayIOS`, `.github/workflows/ios-ci.yml`)
- **Created Clean-Room `FridayCore` Swift Package + `FridayIOS` SwiftUI App:**
  - Ports FRIDAY's Living Neural Core HUD (5 visual theme presets, frosted structured cards, 11-bar emerald-cyan live listening dock, discreet Chat History sheet, Live Briefing, and Control Center) to native **SwiftUI (iOS 16.0+)**.
  - Includes `LocalIntentParser`, `RelativeDateResolver`, `SafeMathEvaluator`, `WakeWordMatcher`, `FridayBrain` (BYOK Gemini `thinkingBudget=0` + function calling + guaranteed pure-text synthesis, OpenAI-compatible, Offline local mode), hardware-backed **iOS Keychain** secret vault (`KeychainSecretVault`), `ElevenLabsClient` + `AVAudioPlayer` + Apple Speech fallback, `AVAudioEngine` + `SFSpeechRecognizer` voice & foreground `"Hey FRIDAY"` wake capture with synthesized 2-note wake chime, and live Open-Meteo / VLR.gg ongoing Valorant scores & active map / Kworb Spotify Top 200 / GamerPower / Google News PH integrations.
  - Added automated **macOS GitHub Actions CI** (`.github/workflows/ios-ci.yml` on `macos-15`) running `swift test`, generating the Xcode project via XcodeGen (`ios/project.yml`), compiling the unsigned Release iPhone app, packaging **`FRIDAY-iOS.ipa`**, and attaching it to GitHub Releases.
  - **Honest verification note:** `FridayCore` unit tests and native `.ipa` compilation are verified on GitHub Actions `macos-15`; physical iPhone sideload testing awaits installation on an actual iOS device via SideStore / AltStore / Sideloadly / Xcode.

### Instant 1-Tap iPhone Safari Web App / PWA (`web-ios/`, `.github/workflows/deploy-ios-pwa.yml`)
- **Zero-Install Full-Screen iPhone Web App on GitHub Pages (`https://entheris.github.io/friday-android/`):**
  - Open in iPhone Safari → Share → **Add to Home Screen** for instant full-screen FRIDAY with zero PC or sideloading required.
  - Includes Service Worker offline shell, Canvas Living Neural Core, 5 theme presets, CORS-verified live Weather (Open-Meteo), live ongoing Valorant matches + active maps (`vlr.orlandomm.net`), free PC game drops (GamerPower), Wikipedia lookup, Spotify deep links, relative-date notes, local memory, Chat History, ElevenLabs Neural voice, and BYOK Gemini/OpenAI.

### Separate Android & iOS Download Links (`README.md`, `docs/IOS_INSTALL.md`)
- Added a prominent top-level **Downloads (Android & iOS)** table in `README.md` with separate direct links for **Android (`app-debug.apk`)**, **iOS Instant Web App (Safari PWA)**, and **iOS Native App (`FRIDAY-iOS.ipa`)**, plus a complete iOS install & sideload guide in `docs/IOS_INSTALL.md`.

## [1.8.7-alpha.1] — Real-Time Live Valorant Match Scores, Active Map Enrichment & 15s Live Refresh

### Real-Time Ongoing Valorant Matches (`ValorantEsportsClient.kt`, `FridayBrain.kt`, `FridayAppContainer.kt`)
- **Added Live Ongoing Match Feed (`live_score`) + Active Map & Round-by-Round Enrichment:**
  - Previously, `ValorantEsportsClient` only queried `upcoming` and `results`, making ongoing live matches invisible (for example, showing upcoming matches instead of the live `LOUD vs ENVY` match in progress on `Summit`).
  - Integrated real-time **`vlrggapi /match?q=live_score`** (with automatic backup via `vlr.orlandomm.net/api/v1/matches?status=live`) plus parallel per-match enrichment (`vlr.orlandomm.net/api/v1/matches/<id>`) delivering exact active map name (e.g., `Summit`), exact round-by-round score, attack/defense half split, format (`Bo1`/`Bo3`), and tournament stage.
  - Always places `LIVE NOW — Ongoing Valorant Matches` at the very top of tool output and Briefing snapshot, tightens live match cache TTL from `2 minutes` to **`15 seconds`**, and adds multi-token matchup filtering so queries like `"ENVY vs LOUD"` cleanly match `"LOUD vs ENVY"`.
- **Narrow On-Device ASR Domain Cleanup (`VoiceController.kt`):**
  - Repairs exact gaming-context on-device ASR slips (such as `"evaluate matches"` → `"Valorant matches"`) while leaving normal English usage (`"evaluate my essay"`) completely untouched.

## [1.8.6-alpha.1] — Continuous Streaming Wake Word, Non-Cutoff Voice Capture & Content-Invariant Owner Voice Identifier

### Continuous Real-Time Streaming "Hey FRIDAY" Wake Word
- **Replaced Brittle RMS Burst-Cutting with Continuous Streaming On-Device SODA (`WakeWordEngine.kt`, `VoiceController.kt`):**
  - Root causes found in live Galaxy S24 logs: (1) our old RMS `startGate` was blind to normal desk-distance voice on Samsung's raw no-AGC `VOICE_RECOGNITION` mic; (2) slicing bursts with zero leading silence clipped opening `"H"`/`"F"` fricatives and made `en-GB` SODA return `error=7` or `"Hey friendly"`; and (3) the wake chime used `USAGE_ASSISTANCE_SONIFICATION` (stream 1 / system volume = muted on DND!).
  - Built `VoiceController.openStreamingWakeSession()` feeding live 50ms AGC-normalized PCM frames continuously into Android 13+ `SpeechRecognizer.createOnDeviceSpeechRecognizer()` (`AMBIENT_CONTINUOUS`) with real-time `onPartialResults` spotting (zero system beep, zero RMS gate guesswork) while keeping a 3.5s raw untouched PCM ring buffer for Owner Voice Lock verification.
  - Added prefixed phonetic coverage (`"hey friendly"`, `"hey fried"`, `"hey frida"`, `"hey freddy"`) while keeping standalone matching strictly `"friday"`/`"fry day"`/`"fridays"` so normal conversation never false-triggers.
  - Switched listening chime audio attributes to `AudioAttributes.USAGE_ASSISTANT` (unmuted media/assistant stream) so the futuristic 2-note wake chime is clearly audible even when system/ring volume is muted.

### Eliminated Mid-Sentence Voice Cutoffs
- **Generous Natural Pacing & Sensitive Soft-Syllable Hold (`VoiceUtteranceRecorder.kt`, `VoiceController.kt`, `SpeakerVoiceprintEngine.kt`):**
  - Widened active command pause tolerance from `1.15s` to **`2.2s`** (`silenceHoldMs = 2200L`) and max continuous duration from `12s` to **`20s`** (`maxDurationMs = 20_000L`).
  - Lowered speech-hold gate to `max(0.0080, floor * 1.28)` with soft-consonant peak helper (`peak > 720`) so softer mid-sentence syllables never prematurely end recording.
  - Added 250ms leading silence + clean software gain normalization (`normalizePcmForAsr`) before piping command PCM into on-device ASR so opening consonants and quieter phrases transcribe cleanly.

### Stronger Owner Voice Identifier & Live Identity UI
- **Content-Invariant Vocal-Tract Timbre Verifier (`SpeakerVoiceprintEngine.kt`, `Models.kt`, `SettingsDiagnosticsScreen.kt`, `FridayViewModel.kt`):**
  - Diagnosed from live S24 logs where the owner's own voice scored `0.75 < 0.76` (rejected by `0.01`) due to volatile MFCC/pitch std-dev swings across different sentences.
  - Upgraded `SpeakerVoiceprintExtractor.verify()` (100% compatible with existing enrolled voiceprints, zero re-enrollment needed!) to weight the content-invariant 14-dim **Core Vocal-Tract Signature** (12 MFCC means + median pitch F0 + mean spectral centroid) at `65%` + full 28-dim vector at `35%`, paired with a tighter F0 anatomy guard (`<=16%` confirmation boost, `>28%` firm impostor penalty) and softer desk-distance extraction support (`p95Rms >= 0.0080f`).
  - Expanded encrypted enrollment capacity to `8` samples, calibrated strictness tiers (`68%` / `74%` / `82%`), upgraded voice message badges to `✓ Owner verified · XX% · XXX Hz`, and added a live **Owner Identity Match Meter** & median pitch profile card in **Settings → Owner Voice Lock**.

## [1.8.5-alpha.1] — Wake-Word Consistency, Live Listening Prompts & Ultra-Fast Music/Thinking Optimizations

### Reliable "Hey FRIDAY" Wake Word & Unmistakable Listening Prompts
- **Fixed `AudioRecord` Mic-Handoff Race Condition (`WakeWordEngine.kt`):**
  - Root cause captured in live S24 logs: `onWakeWordDetected()` previously fired *before* `WakeWordEngine`'s `finally` block stopped and released its `AudioRecord`, causing intermittent mic contention when opening command recording.
  - `WakeWordEngine` now stops and releases its `AudioRecord` 100% before dispatching `onWakeWordDetected()`, pauses cleanly during `THINKING`/`SPEAKING` (eliminating speaker self-triggers), and exposes a live `isListeningForWakeWord: StateFlow<Boolean>`.
- **Multi-Hypothesis N-Best Recognition & Repeated Wake-Phrase Handling (`WakeWordEngine.kt`, `VoiceController.kt`):**
  - Expanded Android 13+ local PCM ASR to return up to 5 N-best hypotheses (`EXTRA_MAX_RESULTS = 5`), checking all hypotheses against `WakeWordMatcher.extractWakeCommandFromHypotheses()` while skipping redundant fallback recognizer stalls (`-450ms` blind spot) on non-speech noise.
  - Iteratively strips repeated wake phrases (`"Hey Friday hey Friday"` → opens active listening instead of sending `"hey Friday"` to the LLM), smoothly tracks ambient room noise floor, and skips the 200ms tap-blanking delay on wake-triggered capture (`VoiceUtteranceRecorder.kt`).
- **Audible Listening Chime & Always-Clear Visual Prompts (`VoiceController.kt`, `HudScreen.kt`, `FridayViewModel.kt`):**
  - Synthesizes a clean 2-note futuristic wake chime (`D5 -> A5`, ~115ms) when `"Hey FRIDAY"` triggers (and a subtle 60ms ping on mic tap), automatically switches to the HUD tab on wake, and displays live emerald standby pills (`● Listening for "Hey FRIDAY" · Tap to speak` / `● Hey FRIDAY · Ready`) transitioning into the glowing emerald-cyan `● Heard "Hey FRIDAY" · Speak now` sonar core + 11-bar waveform dock.

### Ultra-Fast Music Playback, App Launches & Thinking Latency Optimizations
- **18x Faster Cold Song Playback & ~56ms Pre-Warmed Top-400 Playback (`MusicChartsClient.kt`, `LocalIntentParser.kt`):**
  - Broadened `LocalIntentParser` to strip conversational prefixes (`"Can you play me the song Mr lover man"`, `"Could you please play Multo"`, `"Can you open Discord please"`) while guarding against non-music games/chart queries — bypassing two entire LLM round-trips.
  - Pre-warms PH + Global Spotify Top 400 charts asynchronously on launch, adds an L0 RAM resolved-track cache (`<1ms`), fetches daily charts in parallel, and resolves deep cuts in a single fast DDG Lite hop (eliminating the blocking `2MB` totals download and extra `oembed` TLS handshake).
  - Skips auto-TTS over freshly launched Spotify playback so music starts cleanly without voice overlap.
- **Faster Thinking & App Launches (`FridayBrain.kt`, `GeminiReasoningEngine.kt`, `AndroidDeviceActions.kt`, `FridayViewModel.kt`):**
  - Added single-round direct-action fast-finish in `FridayBrain` for device actions (`play_music`, `open_app`, `set_timer`, `set_alarm`, `toggle_flashlight`) when invoked via LLM.
  - Applied zero-latency `thinkingBudget = 0` on fast Round-1 / synthesis turns (compact `128` on multi-step tool synthesis) with cached 400-rejection tracking, trimmed history window to 10 turns, moved user/reply SQLite persistence to async IO using in-RAM cached state, and cached launcher app labels + 24 direct package mappings.

### Verified Results (`58` Unit Tests + Live Galaxy S24 Hardware Benchmarks)
- **Automated Unit Tests:** `58` unique JUnit tests passed (`0` failures) across all 9 modules, covering N-best wake matching, repeated wake phrases, listening chime synthesis, natural music/app intent parsing, single-hop Spotify lookup + L0 caching, and single-round direct-action fast-finish.
- **Live Galaxy S24 Hardware Benchmarks (`SM-S921B`, Android 17 / API 37, `0` crashes):**
  - **Cold deep-cut song (`"Can you play me the song Mr lover man"`):** **`869ms`** from submit to Spotify `PLAYING(3)` (`Mr. Loverman - Ricky Montgomery`), down from `15,750ms` (**18.1x faster**).
  - **Pre-warmed Top-400 song (`"Play Multo on Spotify"`):** **`56ms`** from submit to exact track resolution & Spotify `PLAYING(3)` (`Multo - Cup of Joe`).
  - **App launch (`"Can you open Settings please"`):** Instant local fast-path launch into `com.android.settings`.
  - **Live Gemini + tool query (`"What is the latest Valorant patch"`):** **`3.4s`** total end-to-end (live Riot/VLR check + synthesis + parallel 2-chunk ElevenLabs voice playback).
  - **Visual HUD prompts:** Verified live on S24 (`Listening for "Hey FRIDAY" · Tap to speak`, `Hey FRIDAY · Ready`, and glowing emerald-cyan `Listening · Speak now` waveform dock).

## [1.8.4-alpha.1] — Guaranteed Final Synthesis Pass, Hands-Free "Hey FRIDAY" Wake Word Overhaul & ElevenLabs Live Voice Setup

### Eliminated "Ran Out of Tool Steps" Error
- **Guaranteed Tool-Free Final Synthesis (`FridayBrain.kt`):**
  - Previously, multi-step follow-up questions (such as `"I need a specific time"` triggering 4 consecutive `web_research` rounds) hit `MAX_TOOL_ROUNDS = 4` and discarded all retrieved data with a red `"I ran out of tool steps before finishing"` error card.
  - Added a prompt rule against redundant search loops (`MAX_TOOL_ROUNDS = 3`) and a guaranteed **pure-text final synthesis turn** (flattening all retrieved tool findings with empty `priorToolRounds` so Gemini never returns HTTP 400 when `tools` is omitted), guaranteeing FRIDAY always delivers a clear, grounded answer instead of an error card.

### Overhauled Hands-Free "Hey FRIDAY" Wake Word Reliability
- **Full-Phrase Burst Capture + Hybrid On-Device Phrase Verification (`WakeWordEngine.kt`, `WakeWordMatcher`):**
  - Root cause found from live S24 logs: the old 1.0s wake ring buffer fired mid-syllable on `"Hey"` and immediately failed Owner Voice Lock (`score 0.52 / 0.61 < 0.76`) on the clipped 0.3s fragment, and the wake listener never auto-started on app resume or restarted after replies.
  - Upgraded `WakeWordEngine` to a **2.4-second sliding ring buffer** with adaptive ambient noise-floor calibration and `380ms` post-burst settle so the full `"Hey FRIDAY"` phrase (or a one-breath command like `"Hey FRIDAY, play Multo on Spotify"`) is captured cleanly before evaluation.
  - Added hybrid **Android 13+ on-device phrase matching (`WakeWordMatcher.extractWakeCommand`)** — works out of the box with zero mandatory template enrollment, eliminates knock/cough false triggers, supports **one-breath hands-free commands**, and uses calibrated short-phrase Owner Voice Lock tolerance on wake (`0.48–0.62`, followed by full `0.76` verification on the spoken command).
- **Automatic Lifecycle Start & Resume (`FridayViewModel.kt`, `MainActivity.kt`, `SettingsDiagnosticsScreen.kt`):**
  - Automatically resumes the foreground `"Hey FRIDAY"` listener in `MainActivity.onResume()` and after every completed reply/voice turn when enabled, while cleanly pausing on `onStop()` for zero background battery drain.
- **Smart ElevenLabs Voice Default Selection (`FridayViewModel.kt`):**
  - When fetching your live ElevenLabs voices, automatically prefers crisp FRIDAY/JARVIS voices (`Alice`, `Sarah`, `George`) if your current voice ID isn't in your account's list.

### Verified Results (`56` Unit Tests + Live Galaxy S24 Hardware Verification)
- **Automated Unit Tests:** `56` unique JUnit tests passed (`0` failures) across all 9 modules, including guaranteed `FridayBrain` synthesis after max tool rounds and `WakeWordMatcher.extractWakeCommand()` standalone + one-breath command extraction.
- **Live Galaxy S24 Hardware Verification (`SM-S921B`, Android 17 / API 37, `0` crashes):**
  - Configured your working ElevenLabs API key securely inside Android Keystore on-device (never in source/git), loaded your live 22 ElevenLabs voices, and verified real ElevenLabs `mp3_44100_128` voice preview playback live on S24.
  - Verified follow-up query `"I need a specific time"` after Geminid peak briefing synthesizes cleanly with zero `"ran out of tool steps"` error.
  - Verified `"Hey FRIDAY"` wake-word listener starts cleanly on `onResume()` with zero crashes.

## [1.8.3-alpha.1] — Sub-Second On-Device Voice Pipeline & Live Listening Animations

### Eliminated Voice Command Latency & 2-Minute Hangs
- **Sub-Second Local PCM Transcription on Android 13+ (`VoiceController.kt`, `FridayViewModel.kt`, `SpeakerVoiceprintEngine.kt`):**
  - Diagnosed from live Galaxy S24 logs: Owner Voice Lock's cloud `audio/wav` uploads were timing out sequentially across multiple Gemini models for up to `171s`.
  - Added `VoiceController.transcribePcmLocally()` using Android 13+ (API 33+) **`ParcelFileDescriptor.createPipe()` + `RecognizerIntent.EXTRA_AUDIO_SOURCE`** (tries `createOnDeviceSpeechRecognizer` first, automatically falling back to system `SpeechRecognizer` pipe) to transcribe the exact owner-verified 16 kHz PCM locally in **sub-second turnaround with zero cloud WAV upload**.
  - Added `SpeakerVoiceprintExtractor.trimSilence16k()` with 3-frame (~48ms) sustained-speech edge detection so isolated clicks/taps and leading/trailing silence are stripped cleanly before ASR.
- **Adaptive Ambient Noise-Floor VAD (`VoiceUtteranceRecorder.kt`):**
  - Replaced the fixed `peak > 950` threshold (which got held open for the full 10s by room fans/AC hum) with automatic ambient noise-floor calibration during the initial 220ms warmup and adaptive hysteresis (`speechStart = max(0.024, floor * 2.35)`, `speechHold = max(0.017, floor * 1.65)`), plus a comfortable `1450ms` natural mid-sentence pause window (with instant tap-Stop `■` anytime).
- **Removed Deprecated Model & Cascading Cloud Timeouts (`GeminiReasoningEngine.kt`):**
  - Removed deprecated `gemini-2.5-flash-lite` (HTTP 404) from presets/failover, promoted `gemini-3.5-flash-lite` and `gemini-3.5-flash`, capped cloud fallback ASR to `12s` + max 1 failover, and eliminated the cascading 4-model 38s direct-audio retry loop.

### Unmistakable Live Listening Animation & Double-Tap Protection
- **Live Listening Composer Dock (`HudScreen.kt`, `FridayViewModel.kt`):**
  - While `LISTENING`, the bottom composer dock now transforms with a glowing emerald-cyan border, pulsing live indicator dot, **11-bar real-time animated audio waveform** reacting directly to mic amplitude, crisp `"Listening…"` / live partial text, and a **pulsing glowing Stop (`■`) button** with an expanding halo ring.
  - Added a **`420ms` accidental double-tap debounce** and crisp haptic buzz (`LongPress`) when opening the mic so accidental quick double-taps never cancel listening prematurely, plus auto-dismissal of stale error banners when starting a new voice command.
- **Emerald-Cyan 3-Wave Sonar Core Orb (`FridayVisualizer.kt`, `HudScreen.kt`):**
  - The neural core orb now shifts into luminous **emerald-cyan** with **3 fast-expanding concentric sonar rings** while listening, paired with a pulsing **`● LISTENING · Speak now`** pill right underneath the compact orb in chat mode.

### Verified Results (`54` Unit Tests + Live Galaxy S24 Hardware Verification)
- **Automated Unit Tests:** `54` unique JUnit tests passed (`0` failures) across all 9 modules, including `trimSilence16k` edge-click trimming and deprecated `gemini-2.5-flash-lite` exclusion / `gemini-3.5-flash-lite` ranking.
- **Live Galaxy S24 Hardware Verification (`SM-S921B`, Android 17 / API 37, `0` crashes):**
  - Visually verified the emerald-cyan 3-wave sonar orb, `● LISTENING · Speak now` pill, glowing emerald composer dock with live 11-bar waveform, crisp UTF-8 typography, and pulsing Stop (`■`) button in both Chat and Hero modes.
  - Verified the `420ms` double-tap debounce live (tapping mic twice 150ms apart stayed cleanly in `LISTENING` mode).
  - Live spoken human-voice turnaround with your own enrolled voice awaits your quick tap on the mic button!

## [1.8.2-alpha.1] — ElevenLabs Ultra-Realistic Neural Voice Engine & Direct Spotify Autoplay

### ElevenLabs Neural Voice Integration (`VoiceEngineMode.ELEVENLABS_NEURAL`)
- **Cinema-Grade Human Speech (`NeuralVoiceSynthesizer.kt`, `VoiceController.kt`, `SecretVault.kt`, `Models.kt`):**
  - Integrated ElevenLabs REST v1 TTS using **`mp3_44100_128`** (compatible with **all ElevenLabs plans, including Free Tier**, unlike `pcm_24000` which requires paid Creator+ tiers) with 2-chunk sentence-boundary fast-start prefetching and native Android `MediaPlayer` streaming (`USAGE_ASSISTANT`, `CONTENT_TYPE_SPEECH`) + live orbital amplitude sync and instant barge-in cancellation.
  - Added selectable ElevenLabs models: **`eleven_flash_v2_5`** (ultra-low ~75ms latency), **`eleven_multilingual_v2`** (studio expressiveness & Taglish support), and **`eleven_turbo_v2_5`**.
  - Added curated FRIDAY / JARVIS voice presets (**Alice**, **Charlotte**, **George**, **Daniel**, **Rachel**, **Sarah**, **Lily**, **Brian**), a live **Fetch My Voices** button (`GET /v1/voices`) that loads your personal/cloned/Infinity library voices, and a custom **Voice ID** field — all backed by AES-256-GCM Keystore encryption (`SecretKeys.ELEVENLABS_API_KEY`) with automatic Device HD TTS fallback if quota runs out or offline.
- **Control Center Settings UI (`SettingsDiagnosticsScreen.kt`, `ControlCenterScreen.kt`, `FridayViewModel.kt`, `MainActivity.kt`):**
  - Added the **`ElevenLabs`** selector chip directly inside **Settings → Voice & Persona** alongside Gemini Neural, OpenAI Neural, and Device TTS; saving an ElevenLabs API key automatically activates ElevenLabs mode and fetches your live voices.

### Real Direct Spotify Track Autoplay (Not Just Search!)
- **3-Tier Zero-Key Spotify Track ID Resolver (`MusicChartsClient.kt`, `FridayAppContainer.kt`, `AndroidDeviceActions.kt`):**
  - Upgraded `play_music` (`"Play Multo on Spotify"`, `"Play Bohemian Rhapsody on Spotify"`) to resolve the exact 22-character Spotify Track ID before launching Spotify:
    1. **Tier 1 (Instant Daily Charts):** Searches cached Top 200 Philippines & Global Spotify daily charts (`spotifyTrackId` parsed directly from Kworb).
    2. **Tier 2 (6,300+ Song Historical Catalog):** Searches cached PH Spotify totals catalog with exact-title & artist token scoring (e.g., exact `"Cry"` beats `"no tears left to cry"`).
    3. **Tier 3 (Web + Official Spotify oEmbed Fallback):** Resolves rare deep cuts via public web index + official `open.spotify.com/oembed` title verification.
  - Launches **`Intent(Intent.ACTION_VIEW, Uri.parse("spotify:track:<id>:play")).setPackage("com.spotify.music")`** directly so Spotify immediately enters **`PLAYING`** state instead of stopping on a Search page (with honest search fallback only if a song isn't in any index).

### Verified Results (`54` Unit Tests + Live Galaxy S24 Hardware Verification)
- **Automated Unit Tests:** `54` unique JUnit tests passed (`0` failures) across all 9 modules, including ElevenLabs `mp3_44100_128` synthesis + `xi-api-key` + live `/v1/voices` parsing, and 3-tier Spotify track ID resolution & scoring.
- **Live Galaxy S24 Hardware Verification (`SM-S921B`, Android 17 / API 37, `0` crashes):**
  - `"Play Multo on Spotify"` → resolved `spotify:track:5tlb0AxuzsMWL2GtEppXGX` (`Multo - Cup of Joe`), confirmed live via Spotify UI screenshot & `dumpsys media_session` (**`Multo, Cup of Joe, Silakbo`** actively playing!).
  - `"Play Bohemian Rhapsody on Spotify"` → resolved `spotify:track:4u7EnebtmKWzUH433cf5Qv` via Tier-2 catalog, confirmed live via `dumpsys media_session` (**`state=PLAYING(3)`**, **`Bohemian Rhapsody, Queen, A Night At The Opera`** actively playing!).
  - **Settings → ElevenLabs UI:** Verified `ElevenLabs` voice engine chip, encrypted key field, model chips, curated voice pack chips, custom Voice ID field, and Preview Voice layout cleanly on S24 (live ElevenLabs audio synthesis awaits pasting your personal ElevenLabs API key in Settings!).

## [1.8.1-alpha.1] — Voice Command & Owner Voice Lock Overhaul, Live Spotify Charts & Playback, Android 11–17 Device Action Fixes

### Voice Commands & Owner Voice Lock Reliability Overhaul
- **Transcribe-First Owner Voice Lock Pipeline (`FridayViewModel.kt`, `GeminiReasoningEngine.kt`, `SpeakerVoiceprintEngine.kt`):**
  - Previously, verified voice commands uploaded raw 16 kHz WAV (~262 KB Base64 for 6s) straight into Gemini's full multi-tool loop (hitting the 24s timeout), displayed literally `"[Owner-verified voice command]"`, and completely bypassed `LocalIntentParser`.
  - Added `SpeakerVoiceprintExtractor.trimAndDownsampleForAsr()` (trims leading/trailing silence + 2× downsamples 16 kHz → 8 kHz mono PCM, shrinking WAV size by **70–85%** down to ~35–45 KB) and a dedicated fast, tool-free `GeminiReasoningEngine.transcribeAudio()` (`thinkingBudget = 0`, `temperature = 0.0`, instant Flash failover on 503/429/timeout).
  - Verified owner voice commands now display your **exact spoken words** in the chat bubble & Chat History dropdown, execute deterministic local actions (`open Spotify`, `play <song>`, timers, notes, flashlight) instantaneously via `LocalIntentParser`, and run complex Gemini tool queries text-only with **zero audio re-upload timeouts**. Also raised direct multimodal read timeout to `38s`.
- **Finger-Tap Spike & False Rejection Fix (`VoiceUtteranceRecorder.kt`, `SpeakerVoiceprintEngine.kt`, `Models.kt`):**
  - Discarded the initial **200ms** after orb tap so the loud finger-tap glass thud can no longer falsely latch VAD or corrupt acoustic MFCC extraction (which previously caused `score 0.24` rejections), required 2 consecutive voiced 50ms chunks to latch speech, switched voiceprint `energyGate` from raw `maxRms` to **95th-percentile RMS** (immune to transient spikes), and switched pitch F0 aggregation to **median** (immune to octave-doubling outliers) while keeping full backward compatibility with already-enrolled owner voiceprints.
  - Tuned `VoiceLockStrictness` thresholds cleanly (`Relaxed 0.70`, `Balanced 0.76`, `Strict 0.84`).
- **Standard Android `SpeechRecognizer` Fixes (`VoiceController.kt`):**
  - Fixed a bug passing a `Locale` object instead of a BCP-47 `String` (`Locale.getDefault().toLanguageTag()`) to `RecognizerIntent.EXTRA_LANGUAGE`, added `EXTRA_CALLING_PACKAGE` and natural pause silence thresholds (`1800ms`), guarded against duplicate late Android `onError` callbacks after `onResults`, added automatic one-shot recovery on `ERROR_RECOGNIZER_BUSY`, and recovered non-empty partial transcripts on `ERROR_NO_MATCH`/`ERROR_SPEECH_TIMEOUT`.
- **Voice-Friendly Command Parsing (`LocalIntentParser.kt`):**
  - Stripped leading wake prefixes (`"Hey FRIDAY, ..."`, `"FRIDAY, ..."`) and trailing ASR punctuation/politeness (`?`, `.`, `!`, `"please"`, `"po"`) so spoken commands like `"Hey FRIDAY, what time is it?"`, `"Show my notes."`, and `"Open Spotify please."` execute deterministically every time.

### Live Spotify & Apple Music Charts + Music Playback (`play_music`)
- **Zero-Key Live Music Charts (`MusicChartsClient.kt`, `FridayAppContainer.kt`, `FridayBrain.kt`, `StructuredReplyCards.kt`):**
  - Added `music_charts` tool powered by live **Spotify Daily Top Songs** charts (`kworb.net/spotify/country/{cc}_daily.html` for Philippines, Global, US, UK, Japan, Korea, and 15+ regions) with automatic **Apple Music Top Songs** RSS JSON fallback and 5-minute caching on the shared OkHttp pool.
  - Answers queries like `"whats the top 10 spotify songs in the philippines right now?"` directly with ranked tracks, artists, daily stream counts, chart date, and Spotify-emerald **`SPOTIFY & MUSIC`** cards with clean `"Spotify Charts · Dec 10, 2026 · 2d ago · Checked ..."` footers (zero `"API"` text).
- **Direct Spotify & Music Playback (`AndroidDeviceActions.kt`, `LocalIntentParser.kt`):**
  - Added `play_music` tool (`"Play Multo on Spotify"`, `"Play Alice by GDEE"`) using `MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH` with `spotify:search:` URI and generic music-player fallbacks, plus upgraded `open_app` with common aliases (`yt`, `ig`, `fb`, `msg`, `wa`, `settings`) and direct package fallback for Spotify, YouTube Music, YouTube, Discord, Twitch, and Chrome.

### Android 11–17 Package Visibility & Card Attribution Fixes
- **Fixed Local Device Actions on Android 11–17 (`AndroidManifest.xml`, `AndroidDeviceActions.kt`):**
  - Added missing `<queries>` declarations for `SET_TIMER`, `SET_ALARM`, `DIAL` (`tel:`), `SENDTO` (`smsto:`/`mailto:`), `INSERT` (Calendar events), `MEDIA_PLAY_FROM_SEARCH`, `spotify:`, `com.spotify.music`, and `com.google.android.apps.youtube.music`, and updated `launchIntentSafely()` to handle `ActivityNotFoundException` directly rather than prematurely rejecting on `resolveActivity() == null`.
- **Grounded Card Attribution & Date Polish (`StructuredReplyCards.kt`, `FreshnessTimeFormatter.kt`):**
  - Removed overly broad `"radiant"` keyword trigger (which misclassified astronomy meteor-shower replies as `VALORANT`), strictly grounded every card's source footer in tools that actually executed on that turn, and respected `includeShortDate = false` in `FreshnessTimeFormatter.formatRelativeAgo()` to prevent duplicate chart dates on footers.

### Verified Results (`52` Unit Tests + Live Galaxy S24 Hardware Verification)
- **Automated Unit Tests:** `52` unique JUnit tests passed (`0` failures) across all 9 modules, covering Kworb Spotify PH chart parsing + Apple Music 503 fallback, `GeminiReasoningEngine.transcribeAudio()` failover, tap-spike voiceprint immunity + 8 kHz ASR WAV downsampling, voice-punctuation & Spotify playback parsing, and grounded card attribution.
- **Live Galaxy S24 Hardware Verification (`SM-S921B`, Android 17 / API 37, `0` crashes):**
  - Verified live `"whats the top 10 spotify songs in the philippines right now?"` → called `music_charts`, rendered live ranked Philippines Spotify Top 10 (`#1 Alice — GDEE · 1,424,366 streams`, `#2 ako ang bagyo — SHEAN · 1,270,435 streams`, `#3 Na Para Bang — Mariah Deborah · 851,494 streams`, etc.) in emerald `SPOTIFY & MUSIC` cards with clean date footers.
  - Verified live `"Hey FRIDAY, what time is it?"` → instant `device_status` fast-path.
  - Verified live `"Open Spotify please."` → switched foreground window directly to `com.spotify.music`.
  - Verified live `"Play Multo on Spotify."` → opened Spotify directly on `Multo — Cup of Joe`.
  - Verified live `"Set a timer for 10 seconds"` → opened Samsung Clock (`com.sec.android.app.clockpackage`) on Android 17.
  - Verified orb tap in silent room with Owner Voice Lock active → no tap-thud `score 0.24` false rejection and zero crashes (live spoken human-voice verification awaits your quick test tap on the phone!).

## [1.8.0-alpha.1] — Battery Efficiency & Performance Optimization, Clean Source Labels, Bug Fixes & Hidden Chat History

### Device Battery Efficiency & Performance Architecture (Zero Features Removed)
- **Lifecycle-Aware Adaptive Neural Core Visualizer (`FridayVisualizer.kt`):**
  - Replaced 5 concurrent 120Hz `infiniteRepeatable` Compose animations with ONE unified lifecycle-aware clock: suspends completely on `ON_PAUSE`/`ON_STOP` (**0% background GPU/CPU drain**), runs gentle idle breathing at **~28 fps** (allowing LTPO OLED displays like the Galaxy S24 to downclock and save significant display + GPU power), and snaps instantaneously to full native refresh rate during `LISTENING`, `THINKING`, and `SPEAKING`.
  - Pre-hoisted static filament weights and `Brush` color lists outside `Canvas.onDraw` to slash per-frame GC churn.
- **Cached GPU Shader Backdrop (`HudScreen.kt`):**
  - Replaced `HudScreen`'s continuous 120fps full-screen radial gradient `drawBehind` redraw with `drawWithCache`, caching dual-nebula shaders in GPU memory with zero continuous idle redraws.
- **Single Shared HTTP Connection & Thread Pool (`FridayAppContainer.kt`, `OpenMeteoWeatherClient.kt`, `ValorantEsportsClient.kt`, `GamingCommunityClient.kt`, `WebResearchClient.kt`):**
  - Consolidated all 10 AI & integration clients onto **1 shared `OkHttpClient`** (`ConnectionPool(5, 45s)` + shared `Dispatcher`), eliminating 9 redundant thread pools and keep-alive pools, cleanly evicting sockets on `release()`, and tuning cache TTLs (`Weather 5m`, `Gaming 3m`, `Valorant 2m`, `WebResearch 60s` — all bypassed on manual Refresh).
- **Keystore Handle Caching, SQLite WAL & Zero-Leak Voice Lifecycle (`CryptoBox.kt`, `SqliteEventStore.kt`, `VoiceController.kt`, `MainActivity.kt`):**
  - Cached the opaque `SecretKey` handle inside `AndroidKeyStoreCryptoBox` (eliminating redundant per-row `keystore2` Binder IPC on startup and chat loads).
  - Enabled **SQLite WAL mode**, switched DB storage to compact JSON (35–50% smaller encrypted payloads), replaced full-table scans on fact upserts & note toggles with O(1) indexed queries, hoisted speech regexes + closed `VoiceController`'s coroutine scope in `release()`, and auto-paused transient mic capture on `MainActivity.onStop()`.

### Hidden Minimalist Chat History Mini Dropdown
- **Encrypted Multi-Session History (`Models.kt`, `EventStore.kt`, `SqliteEventStore.kt`, `FridayViewModel.kt`, `HudScreen.kt`):**
  - Safe in-place SQLite v1 → v2 schema migration storing auto-titled encrypted conversation threads (`chat_sessions` + indexed `session_id` on `messages`).
  - Anchored discreetly to the existing **`● FRIDAY`** top-left pill (adding **zero** new top-bar buttons): tapping `● FRIDAY` opens a compact frosted smoked-glass mini dropdown (`CONVERSATIONS`, `+ New`, timestamp + message count, 1-tap full conversation restore, and discreet per-thread delete). Starting a new chat archives the current thread instead of erasing it.

### Clean Card Source Footers & Bug Fixes
- **Zero `"API"` Text on Cards (`StructuredReplyCards.kt`, `WorldMonitorScreen.kt`):** Cleaned all card footers to natural names (`Riot & VLR.gg`, `Open-Meteo`, `Steam PH & GamerPower`, `IGN · PC Gamer · Dexerto`, `Twitch`, `PH & Local News`, `Web cross-check`).
- **Fixed Weather City Temporal Suffix Parsing (`LocalIntentParser.kt`, `OpenMeteoWeatherClient.kt`):** Stripped trailing phrases like `"right now"`, `"today"`, `"tonight"`, `"currently"`, `"please"`, `"po"` so queries like `"what is the weather in Tokyo right now?"` geocode `"Tokyo"` cleanly instead of failing.
- **Fixed Cross-City Home Weather Overwrite (`FridayAppContainer.kt`):** Querying weather for another city (e.g. Tokyo) no longer overwrites your home city (`Bacolod City`) temperature on the Hero HUD greeting and Quick-Glance pill.
- **Telemetry Micro-Pill Fit (`FridayTelemetryRibbon.kt`):** Compacted `2.3GB` so charging telemetry (`⚡90% · 36.1°C · Wi-Fi · 2.5GB · 1.4s ▾`) fits cleanly without ellipsis.

### Verified Results (`48` Unit Tests + Live Galaxy S24 Verification)
- **Automated Unit Tests:** `48` unique JUnit tests passed (`0` failures) across all 9 modules (including new tests for multi-session encrypted chat history, `"Tokyo right now"` weather parsing, and zero-`"API"` footer verification).
- **Live Galaxy S24 Hardware Verification (`SM-S921B`, Android 17 / API 37, `0` crashes):**
  - **Real `dumpsys gfxinfo` Frame Telemetry:** `3,833` frames rendered, **99.01% jank-free** (`38` janky frames = `0.99%`), **50th percentile = `8ms`**, `90th = 18ms`, `95th = 20ms`.
  - **Hidden Chat History Dropdown:** Verified SQLite v1 → v2 upgrade in-place, archiving multiple threads, opening the frosted mini dropdown from `● FRIDAY ▾`, 1-tap restoring the previous Valorant thread intact, and deleting synthetic test threads cleanly.
  - **Clean Footers & Weather Bug Fix:** Verified `Riot & VLR.gg · Patch Nov 24, 2026 (18d ago)` (zero `"API"`), `"what is the weather in Tokyo right now?"` (`9.4°C`, `1.4s`), and home-city `Bacolod City` temperature isolation.

## [1.7.0-alpha.1] — Relative Date Auto-Resolution, Semi-Transparent Freshness Footers & Live Tactical Telemetry HUD

### Smart Relative Date Resolution (Notes, Reminders & Brain Context)
- **Automatic Relative Date Scanner (`RelativeDateResolver.kt`, `Models.kt`, `LocalIntentParser.kt`, `FridayAppContainer.kt`, `FridayViewModel.kt`):**
  - Automatically scans vague dates and times inside notes/reminders (`"add a note, meeting on Monday."` → **`Mon, Dec 14, 2026 (in 2d)`**; `"add a note, dentist next Friday at 3pm"` → **`Fri, Dec 18, 2026 · 3:00 PM (in 6d)`**; plus `tomorrow`, `day after tomorrow`, `in N days/weeks`, `this weekend`, and explicit month/day with year rollover).
  - Stores resolved `dueDateIso` and `dueDateLabel` directly on encrypted `NoteItem` records (backward-compatible with existing stored notes), renders a dedicated calendar date + countdown pill and `Added` stamp at the bottom of every note card in `MemoryVaultScreen.kt`, and injects a live 7-day calendar reference into `FridayBrain.kt` so FRIDAY stays date-accurate across every conversation.

### Latest-First Feeds & Semi-Transparent Card Freshness Footers
- **Unified Timestamp Parser & Relative Age Formatter (`FreshnessTimeFormatter.kt`, `WorldMonitorClient.kt`, `ValorantEsportsClient.kt`, `GamingCommunityClient.kt`, `WebResearchClient.kt`, `OpenMeteoWeatherClient.kt`):**
  - Parses RFC-1123 RSS, ISO-8601, and GamerPower timestamps across all live integrations, sorts headlines, Valorant VLR news, Google News PH results, and GamerPower giveaways (`sort-by=date`) **strictly newest-first**, and exposes structured `ValorantLiveSnapshot` patch release dates (`v13.11.00.6022148`, released `Nov 24, 2026 (18d ago)`).
- **Semi-Transparent Freshness Footers on Every Update Card (`WorldMonitorScreen.kt`, `StructuredReplyCards.kt`, `MemoryVaultScreen.kt`):**
  - Added a subtle, semi-transparent bottom metadata footer (`alpha ~0.58`) across chat reply cards, Briefing Weather / Valorant / Free PC Games / Steam PH / News cards, and encrypted Notes/Memory cards showing exact live provenance, how many minutes/hours/days ago updates or patches were posted, or exact scheduled dates & countdowns.

### Stark-Style Live Tactical Systems Telemetry HUD
- **Collapsible Live Telemetry Micro-Pill & Frosted 2×2 Systems Overlay (`DeviceTelemetryProbe.kt`, `FridayTelemetryRibbon.kt`, `HudScreen.kt`):**
  - Added a whisper-thin semi-transparent telemetry strip beneath the HUD top bar displaying 100% real Android hardware telemetry (`battery %`, `battery °C`, active network transport `Wi-Fi / Cellular / Offline`, live free RAM, and real last AI response latency).
  - Tapping expands a frosted **Tactical Systems Telemetry** drawer showing real Power & Thermals, RAM utilization, Internal Storage headroom, Link status, active Gemini model, voice pack, and live verified-check session counter.

### Verified Results (`47` Unit Tests + Live Galaxy S24 Hardware Suite)
- **Automated Unit Tests:** `47` unique JUnit tests passed (`0` failures) across all 9 modules (including new tests for `RelativeDateResolver`, `FreshnessTimeFormatter`, comma-prefixed note parsing, `ValorantLiveSnapshot` newest-first sorting, and per-card freshness footers).
- **Live Galaxy S24 Hardware Verification (`SM-S921B`, Android 17 / API 37, `0` crashes):**
  - **Tactical Systems Telemetry HUD:** Verified both collapsed micro-pill and expanded 2×2 frosted overlay displaying live Galaxy S24 readings (`52% · 31.1°C · Wi-Fi · 2.4 GB / 7.1 GB RAM · 34 GB free · gemini-2.5-flash`).
  - **Automatic Relative Date Notes:** Verified `"add a note, meeting on Monday."` (`17ms` local match → `Mon, Dec 14, 2026 · in 2d`) and `"add a note, dentist next Friday at 3pm"` (`15ms` → `Fri, Dec 18, 2026 · 3:00 PM · in 6d`) in both chat cards and Memory Vault, then cleaned up synthetic test items.
  - **Valorant Patch Recency & Briefing Footers:** Verified `"when was the last valorant patch posted and what is the latest VCT news?"` (`v13.11.00.6022148`, `Nov 24, 2026 · 18d ago`) with semi-transparent `Riot API & VLR.gg` footers, newest-first Briefing VLR (`Posted Just now`, `10h ago`, `20h ago`), newest-first Free PC Games (`1d–2d ago`), Steam PH (`Updated just now`), and Bacolod & Negros headlines (`19h–22h ago`).
  - **5-Tool Parallel `Catch me up`:** Completed in `4.0s` total with separated color-coded cards + semi-transparent freshness footers on every card and zero wasted Gemini TTS 429 retries thanks to the new cooldown cache.

## [1.6.1-alpha.1] — Full-Suite Hardware Audit Polish, Clean RSS Entity Sanitizer & Instant TTS Quota Cooldown

### Fixes & Polish Discovered via Exhaustive Live Galaxy S24 Testing
- **Shared RSS/HTML Sanitizer & Word-Boundary Truncator (`HtmlSanitizer.kt`, `WorldMonitorClient.kt`, `GamingCommunityClient.kt`, `ValorantEsportsClient.kt`, `WebResearchClient.kt`):**
  - Decodes all named HTML entities (`&hellip;`, `&mdash;`, `&rsquo;`, `&nbsp;`, etc.), decimal numeric entities (`&#8230;`, `&#8217;`), and hex entities (`&#x201D;`), strips WordPress `"The post ... appeared first on ..."` boilerplate trailers, and truncates strictly on word boundaries with clean `…` ellipses (eliminating raw `&#8230;` codes and mid-word cuts in Briefing cards).
- **Zero-Wait Gemini TTS Quota Cooldown (`NeuralVoiceSynthesizer.kt`):**
  - Caches any Gemini TTS model returning HTTP 429 `limit: 0` (e.g., Free Tier `gemini-2.5-pro-preview-tts`) for 6 hours and daily-exhausted models for 15 minutes (scoped per API key), eliminating wasted HTTP 429 retry stalls and falling back instantaneously to HD Device TTS.
- **Sharper Topic Card Badges & Context Follow-Up Chips (`StructuredReplyCards.kt`, `HudScreen.kt`, `FridayAppContainer.kt`):**
  - Tightened `LOCAL BRIEF`, `VALORANT`, `GAMING`, and `STEAM & DEALS` classification so provincial/local news reliably displays `LOCAL BRIEF`, general PC Gamer/Steam-charts news displays `GAMING` (reserving `STEAM & DEALS` for actual prices/discounts/giveaways), and follow-up esports coaching cards display `VALORANT`.
  - Fixed follow-up chip priority so weather replies suggest local news/Valorant/notes instead of repeating weather, prevented saved Valorant agent names (e.g. `Jett`) from generating esports team chips, added TalkBack `contentDescription` on the HUD composer, and polished instant local memory/note confirmation messages.

### Verified Results (`43` Unit Tests + Exhaustive Live Galaxy S24 Suite)
- **Automated Unit Tests:** `43` unique JUnit tests passed (`0` failures) across all 9 modules (`app`, `core-common`, `core-memory`, `core-tools`, `core-brain`, `core-voice`, `feature-integrations`, `feature-notifications`, `feature-vision`), including 3 new regression tests for `HtmlSanitizer`, Gemini TTS `limit: 0` skip caching, and card classification.
- **Live Galaxy S24 Hardware Verification (`SM-S921B`, Android 17 / API 37, `0` crashes):**
  - **Cinematic Launch Animation & Cyber Violet Icon:** Verified live holographic ignition overlay (`FRIDAY · NEURAL CORE ONLINE`) and Cyber Violet adaptive icon.
  - **Accuracy Cross-Check (`PRX Alecks`):** Ran 3 live checks (`valorant_esports` + `web_research`), confirmed Alexandre `"alecks"` Sallé re-signed as Paper Rex head coach ahead of the 2027 VCT season, distinguished Full Sense's coaching staff (`cbbk`), and displayed expandable `✓ Verified · 3 live checks ▾` trace with zero extrapolation.
  - **5-Tool Parallel `Catch me up`:** Confirmed `Completed tool round 1 with 5 calls (parallel=true)`, separated `WEATHER`, `LOCAL BRIEF`, `VALORANT`, and `STEAM & DEALS` cards with personalized memory context, and clean follow-up chips.
  - **Niche & Multilingual Prompts:** Verified Taglish dual-city parallel weather (`Bacolod City 28.2°C` vs `Tokyo 9.9°C`), exact Steam PH pricing (`Project Zomboid` `-40%` at `₱449`), and live USD → PHP exchange rate cross-check (`2 live checks`).
  - **Encrypted Local Memory, Notes, Math & Device Telemetry:** Verified encrypted memory save, note creation, fresh-chat contextual recall (`VALORANT` + `PERSONAL` cards), Memory Vault inspection/deletion, exact complex math (`405`), and real-time clock + battery telemetry (`57%`).
  - **Safety Gate, Briefing & Themes:** Verified Amber Alert `Confirm Action` dialog on `draft_sms` + safe `Cancel` with zero SMS sent, clean Briefing RSS snippets (zero HTML entities/mid-word cuts) + individual Valorant / Free PC Games / Steam PH cards, live `Cyber Violet` ↔ `Arc Cyan` theme morphing, and Studio Neural Voice (`gemini-2.5-flash-preview-tts/Aoede` @ 24 kHz PCM) with graceful HD Device TTS fallback.
- **Not Verified Without User Credentials:** Twitch Helix live queries (requires user's Twitch Client Secret in Settings -> Voice & AI) and OpenAI / Ollama provider calls (requires user's OpenAI key or local Ollama endpoint).

## [1.6.0-alpha.1] — Cyber Violet Holographic Icon, Launch Sequence, Live Fact Cross-Check & Parallel Speed Boost

### Visual Identity & App Launch
- **New Cyber Violet Holographic Launcher Icon (`ic_launcher_foreground.xml`, `ic_launcher_background.xml`, `ic_launcher_monochrome.xml`):** Replaced the old gold launcher icon and home widget tint with a glowing Cyber Violet & Ice Indigo neural core vector icon with radial nebula backdrop, dual orbital telemetry arcs, smoked inner sphere, 5 gradient plasma filaments, and Material You monochrome icon support.
- **Cinematic Holographic Launch Animation (`FridayLaunchOverlay.kt`, `MainActivity.kt`):** Added a ~1.35s Stark-inspired holographic boot sequence (singularity bloom, twin expanding shockwave rings, counter-rotating telemetry arcs, symmetrically igniting 7-filament core, sweeping tracked `FRIDAY · NEURAL CORE ONLINE` wordmark, smooth zoom-fade handoff into the live HUD, tap-to-skip, dynamically tinted to your active theme) plus deep space `#05050B` native `windowBackground`.

### Accuracy Verification & Speed Upgrades
- **Strict Anti-Extrapolation & Live Fact Cross-Check (`FridayBrain.kt`, `ValorantEsportsClient.kt`, `WebResearchClient.kt`):**
  - Preserved `<description>` snippets and `<pubDate>` timestamps from VLR.gg RSS and Google News PH RSS instead of feeding bare headlines, preventing unwarranted extrapolations (such as assuming someone left a previous team when a headline only mentions an analyst role).
  - Added explicit anti-extrapolation and mandatory live `web_research` cross-check rules for roster moves, role changes, and surprising claims, plus a `✓ Verified · N live checks ▾` emerald indicator on grounded replies in `HudScreen.kt`.
- **Fluid Low-Latency Execution (`FridayBrain.kt`, `GeminiReasoningEngine.kt`, `WebResearchClient.kt`):**
  - Upgraded `FridayBrain` multi-tool rounds to execute concurrent tool calls **truly in parallel** (`coroutineScope + async + awaitAll`).
  - Parallelized Google News PH RSS + DuckDuckGo lookups inside `WebResearchClient`.
  - Tuned `GeminiReasoningEngine` on `gemini-2.5-flash` with `thinkingBudget = 256` (cutting multi-second hidden thinking stalls while keeping factual verification sharp, with automatic HTTP 400 fallback if unsupported) and tighter `temperature = 0.35`.
  - Added short-TTL in-memory caches (`45s–90s`, bypassed on manual Briefing refresh) across Weather, Valorant, Gaming Community, and Web Research for instant follow-up turns.
- **Includes all `1.5.1-alpha.1` card-separation upgrades:** Color-coded separated topic/game cards in chat + individual Valorant, Free PC Games, and Steam PH cards in Briefing.

### Verification Status
- **Automated Unit Tests:** `40` unique JUnit tests passed (`0` failures) across all 9 modules.
- **Live Galaxy S24 Hardware Verification:** Completed in full (`SM-S921B`, Android 17 / API 37, `0` crashes) and rolled directly into `1.6.1-alpha.1` with fixes for every minor UI/RSS/TTS detail spotted during hardware testing.

## [1.5.1-alpha.1] — Scannable Topic-Separated Chat Cards & Individual Game/Deal Briefing Cards

### Readability & Card Separation Upgrades
- **Smart Topic-Separated Chat Cards (`StructuredReplyCards.kt`, `HudScreen.kt`):**
  - Automatically splits multi-topic and multi-game FRIDAY replies into distinct, color-coded frosted glass cards with crisp category pills (`WEATHER`, `LOCAL BRIEF`, `VALORANT`, `STEAM & DEALS`, `GAMING`, `TWITCH`, `PERSONAL`), generous spacing, and smooth staggered entrance animations.
  - Pulls short intro greetings and trailing follow-up questions cleanly outside the cards so they read naturally, and normalizes stray mid-sentence line wraps while keeping single-topic answers in one compact card.
- **Individual Game, Giveaway & Valorant Cards in Briefing (`WorldMonitorScreen.kt`):**
  - Separated every **Valorant** update/match into its own tappable card with a `VLR` / `MATCH` badge and a compact live patch pill (`v13.11.00.6022148`).
  - Separated every **Free PC Game** giveaway into its own card with a bright emerald `FREE` pill badge, platform subtitle, and original value.
  - Separated every **Steam Philippines** deal into its own card with crisp `₱` pricing and discount badge (`-90%`, `-40%`).

### Verified Results (`39` Unit Tests + Live Galaxy S24 Verification)
- **Automated unit tests:** `39` unique JUnit tests passed (`0` failures) across all 9 modules (including 3 new `AssistantReplyParserTest` cases).
- **Live Galaxy S24 (`SM-S921B`, Android 17 / API 37, `0` crashes):** Installed `1.5.1-alpha.1-debug` and verified separated color-coded topic cards (`STEAM & DEALS`, single-card Valorant reply, and clean detached follow-up questions) live on OLED hardware.

## [1.5.0-alpha.1] — Tailored Context Engine, Holographic Motion Polish & Full-Suite Verification

### Tailored Personalization & Context-Aware Responses
- **Personalized Context Engine (`FridayBrain.kt`, `FridayViewModel.kt`):**
  - Injects home city (`defaultCity`), cached live ambient weather, saved personal memory facts, and active open notes/tasks directly into FRIDAY's context.
  - Dynamically updates FRIDAY's Hero greeting with time of day, live local temperature/condition (e.g., *"Late session, boss. Bacolod City is 27° and clear sky. What are we diving into?"*), and open notes count.
  - Strengthened FRIDAY's executive briefing persona: zero generic chatbot boilerplate, sharp insight-first answers, proactive multi-tool parallel synthesis (e.g., `"Catch me up"`), and specific contextual follow-ups tied directly to the answer.
  - Added human-friendly live tool cues during multi-tool runs (e.g., *"Running 4 live checks in parallel, boss…"*).
- **Dynamic Quick-Glance & Context-Tailored Follow-Up Chips (`HudScreen.kt`):**
  - Hero quick-glance pills adapt dynamically to live city weather and saved memory facts (e.g., surfacing saved favorite Valorant teams automatically alongside `Catch me up`, `Valorant Updates`, `Steam PH & Free Drops`, and `Bacolod News`).
  - Renders 2–3 context-tailored one-tap follow-up chips beneath the latest assistant reply based on the tools & topic just discussed.

### UI Craft & Rich Fluid Animations
- **Living Holographic Neural Core Motion (`FridayVisualizer.kt`):**
  - Added 6 orbiting luminous micro-particles along tilted harmonic paths, concentric expanding acoustic/radar pulse shockwave rings during active states, spring-animated sizing between Hero (`212.dp`) and compact conversation mode (`90.dp`), and liquid color interpolation (`animateColorAsState`) across all 5 themes.
- **Atmospheric Motion, Shimmer & Haptics (`HudScreen.kt`, `MainActivity.kt`, `ControlCenterScreen.kt`, `WorldMonitorScreen.kt`):**
  - Added gently drifting dual-nebula OLED ambient background glow.
  - Added a sweeping frosted-glass **Thinking Shimmer Card** displaying live tool progress while FRIDAY works.
  - Added `AnimatedContent` screen transitions between HUD, Briefing, and Settings tabs, `animateItem()` spring placement on message & briefing cards, expandable trace animations, and tactile haptic feedback.
- **Briefing Valorant Live Pulse (`WorldMonitorScreen.kt`):**
  - Added a live **Valorant · Live Patch & VCT Pulse** card alongside **Gaming Hub · Live Drops & Steam PH** and parallel Bacolod/Negros, Philippines, and Asia headlines (all fetched concurrently).

### Verified Results (`36` Unit Tests + Live Galaxy S24 Hardware Suite)
- **Automated unit tests:** `36` unique JUnit tests passed (`0` failures) across all 9 modules.
- **Live Galaxy S24 hardware verification (`SM-S921B`, Android 17 / API 37, `0` crashes):**
  - Verified tailored live greeting (`Bacolod City is 27° and clear sky`), orbiting core particles, and live **Thinking Shimmer Card** (`Running 4 live checks in parallel, boss...`).
  - Verified **4-tool single-round parallel synthesis** (`get_weather` + `web_research` + `valorant_esports` + `gaming_community`) producing a crisp, zero-boilerplate executive briefing covering Bacolod weather, local Bacolod news, Valorant Patch 13.11 + VLR.gg roster updates, and Steam PH `₱` deals — spoken aloud via `gemini-2.5-flash-preview-tts/Aoede` (`3.01 MB` 24 kHz PCM, 1 request, zero errors).
  - Verified context-tailored follow-up chips (`Gaming & free drops`, `Top Valorant Twitch`, `Set 15m match timer`), full Briefing Hub (**Valorant Live Pulse** + **Gaming Hub** + **Bacolod & Negros / Philippines / Asia & World**), and live `Arc Cyan` ↔ `Cyber Violet` theme morphing.

## [1.4.0-alpha.1] — Cyber Violet Living Neural Core HUD, Multi-Theme Engine & Live Gaming/Valorant Hub

### Redesigned UI & Live Theme System
- **Cyber Violet & Ice Indigo Default Theme + 5 Instant Presets (`FridayTheme.kt`):**
  - Replaced the amber colorway with a deep space-black + electric violet & ice-indigo palette (`#05050B`, `#A78BFA`, `#6366F1`, `#E0E7FF`), backed by a live reactive theme engine with **5 instant 1-tap presets** in Settings (`Cyber Violet`, `Arc Cyan`, `Liquid Titanium`, `Crimson Tech`, `Emerald Matrix`).
- **Living Neural Core HUD (`FridayVisualizer.kt`, `HudScreen.kt`):**
  - Re-engineered FRIDAY's centerpiece into a multi-layered holographic neural core with nebula radial aura, dual rotating telemetry arcs, counter-rotating dashed orbital ring + glowing node, smoked frosted-glass inner sphere, and 7 audio-reactive ice-violet plasma filaments.
  - Added deep-space radial ambient glow backdrop, frosted smoked-glass conversation cards with vertical luminous accent strips, gradient-bordered floating glass composer dock, and live **Quick-Glance Glass Pills** (auto-warmed Bacolod City weather, Valorant Updates, Gaming & Free Drops, Bacolod News).

### New & Upgraded APIs (Zero-Config Out of the Box)
- **General Gaming Community Hub (`GamingCommunityClient.kt`):** Zero-key parallel API aggregating **Steam Philippines Featured Categories** (top sellers & PHP `₱` specials), **GamerPower Live Free Games & Giveaways**, and **IGN / PC Gamer / Dexerto** RSS feeds — available both via FRIDAY chat (`gaming_community` tool) and inside **Briefing -> Gaming Hub**.
- **Valorant Updates & Esports (`ValorantEsportsClient.kt`):** Zero-key parallel client combining live **Riot/Valorant patch version** (`valorant-api.com`), **VLR.gg news & roster headlines**, and **live/upcoming/recent VCT esports matches** (`vlrggapi`), while still honoring optional custom HenrikDev / PandaScore keys.
- **Twitch Helix Enhancements (`TwitchClient.kt`):** Added game-category live stream lookup (`/helix/games` -> `/helix/streams?game_id=...`), automatic OAuth2 `client_credentials` token minting/refreshing for Confidential apps, and a one-tap **Test Twitch** button in Settings.
- **Gemini Free-Tier TTS Quota Saver (`VoiceController.kt`):** Uses 1 single Gemini TTS request per reply (doubling effective daily free-tier capacity), removes deprecated `404` TTS model IDs, and falls back smoothly to HD device TTS with clear status feedback if Google's 10/day free TTS quota is reached.

### Verified on Real Hardware (Samsung Galaxy S24, `SM-S921B`, Android 17 / API 37)
- **Unit tests:** `33` unique JUnit tests passed (`0` failures) across all 9 modules.
- **Live Galaxy S24 hardware verification (`0` crashes, strict foreground window checks):**
  - Verified **Cyber Violet Living Neural Core** hero HUD with live auto-fetched `Bacolod City · 27°` Quick-Glance pill.
  - Verified live **Valorant Updates** delivering Riot patch `13.11.00.6022148`, VLR.gg roster headlines, and Red Bull Home Ground 2026 + Pacific Kickoff match schedules/results.
  - Verified live **Gaming Community Updates** delivering IGN & PC Gamer headlines, live GamerPower free PC giveaways (`Call of Juarez: Gunslinger`, `Will Glow the Wisp`, `Best Plumber`), and live Steam Philippines PHP deals (`Project Zomboid ₱449 -40%`, `Ace Combat 8 ₱2097 -30%`, `Spyro Reignited ₱240 -90%`).
  - Verified live **Appearance & Theme** 5-preset switcher and **Briefing Gaming Hub** UI on OLED hardware.

## [1.3.0-alpha.1] — Studio Neural Voice Packs, Direct Local/Esports Intelligence & UI Polish

### Added & Upgraded
- **Natural Studio Neural Voice Engine (`:core-voice`):**
  - Replaced robotic Android system TTS default with `NeuralVoiceSynthesizer` supporting **Gemini Native Speech Generation** (`gemini-2.5-flash-preview-tts`, `gemini-3.1-flash-tts`, `gemini-2.5-pro-preview-tts` — works with your existing Gemini API key, zero extra accounts) and **OpenAI Neural TTS** (`gpt-4o-mini-tts` raw 24 kHz PCM), with automatic offline fallback to high-quality Android TTS.
  - Added 8 Gemini voice packs (`Aoede`, `Kore`, `Leda`, `Zephyr`, `Callirrhoe`, `Autonoe`, plus deeper Jarvis-style `Charon` and `Fenrir`) and 5 OpenAI neural voices (`Nova`, `Sage`, `Shimmer`, `Coral`, `Onyx`).
  - Streams raw 24 kHz 16-bit PCM directly through Android `AudioTrack` (`USAGE_ASSISTANT`) while computing real-time chunk RMS amplitude to animate the 5-bar champagne-gold visualizer on every syllable, with instant barge-in and clean hardware tail-drain.
  - Added a 2-chunk fast-start synthesis pipeline: splits long replies at a clean sentence boundary so FRIDAY starts speaking within ~3–4 seconds while prefetching the rest in parallel.
- **Direct JARVIS/FRIDAY Responses (Zero Deflection, Clean Rich Text):**
  - Upgraded `WebResearchClient` to combine live **Google News Philippines RSS Search (`hl=en-PH&gl=PH`)** + **DuckDuckGo Instant Answer** + **Wikipedia** + direct HTTPS webpage excerpts (zero API key required).
  - Upgraded `WorldMonitorClient` to fetch all 7 feeds in **parallel** (`coroutineScope + async`) and added **Visayan Daily Star** and **Digicast Negros** (`Bacolod & Negros` category) alongside GMA News, Inquirer, Rappler, Philstar, and BBC Asia, with automatic one-time migration for existing installs.
  - Strengthened `FridayBrain` system prompt to always execute tools and report verified facts directly without telling the user to check external websites and without raw markdown asterisks.
  - Added `formatAssistantRichText()` in `HudScreen` to cleanly style any bold/italic/bullet formatting without showing raw `*` tokens, plus a top-bar **New Chat** button.
- **Multi-API Resilience & Zero-Friction Upgrades:**
  - **Valorant Esports (`ValorantEsportsClient`):** Uses configured HenrikDev / PandaScore endpoint + key when provided, and automatically falls back to live open VLR.gg JSON schedules & results (`upcoming` + `results`) when no key is set or HenrikDev returns unauthorized.
  - **Twitch Helix (`TwitchClient`):** Accepts either a Twitch Client Secret (automatically exchanged via OAuth2 `client_credentials` at `id.twitch.tv/oauth2/token` and cached in memory) or a direct OAuth Access Token, plus `/search/channels?live_only=true` fallback for channel/game searches.
  - **UI Polish (`SettingsDiagnosticsScreen`, `WorldMonitorScreen`, `MemoryVaultScreen`, `ToolsHubScreen`):** Redesigned Settings into sleek Deep Carbon + Warm Amber rounded cards with a top **Voice & Persona** neural voice-pack picker and Preview Voice button; fixed horizontal overflow on Briefing's `Change` city action and balanced single-line Memory action buttons.

### Verified on Real Hardware (Samsung Galaxy S24, `SM-S921B`, Android 17 / API 37)
- **Unit tests:** `31` unique JUnit tests across all modules (`0` failures), including `MockWebServer` tests for Gemini/OpenAI Neural TTS, Google News PH + DuckDuckGo search, Open-Meteo geocoding fallback, parallel RSS parsing, Twitch OAuth2 client-credentials exchange & channel search, Valorant HenrikDev + VLR.gg fallback, Gemini 503/404 failover & `thoughtSignature` preservation, and OpenAI-compatible tool-calling + fallback.
- **Live Galaxy S24 hardware verification (`0` crashes):**
  - **Neural Voice (`gemini-2.5-flash-preview-tts/Aoede` @ 24 kHz PCM):** Verified live synthesis and `AudioTrack` playback across multiple turns (`2.02 MB`, `879 KB`, `257 KB`, `611 KB`, `123 KB`), animating the orbital gold visualizer in real time.
  - **Direct Bacolod City Local News (`web_research` + Gemini):** Delivered live Bacolod headlines (MMFF Grand Float Parade in Bacolod, Batang Pinoy, Code White, local reports) directly with zero deflection and zero raw asterisks.
  - **Briefing Screen (Parallel RSS + Open-Meteo):** Loaded `Bacolod City, Western Visayas, Philippines` weather (`27°C Partly cloudy`) and live `Bacolod & Negros` (`Visayan Daily Star`, `Digicast Negros`), `Philippines`, and `Asia & World` headlines in under 4 seconds with clean layout.
  - **Valorant Esports Live Schedule:** Delivered live upcoming Red Bull Home Ground 2026 matches (`Fnatic vs G2 Esports`, `Envy vs YFP`, `Shopify Rebellion Black vs LOUD`, `T1 vs Fnatic`, `100 Thieves vs Sentinels`) directly.
  - **Live Gemini 503 Auto-Failover:** Verified live recovery when `gemini-2.5-flash` returned a transient `HTTP 503` — FRIDAY automatically discovered and failed over to `gemini-3.1-flash-lite` in `1.2s` with zero user-facing errors.
  - **Twitch Helix:** Confirmed honest HTTP 401 expiry notice on the device's previously saved credential; live Twitch stream listing requires pasting a valid Twitch Client ID + Client Secret (or fresh OAuth token) in Settings.
  - **Local Tools & UI Audit:** Verified `calculate 18 * 24 = 432`, settings migration, and visual screenshots of HUD, Briefing, Settings (`Voice & Persona`, `Memory`, `Tools`).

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
