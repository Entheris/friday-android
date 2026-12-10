# FRIDAY Real-Device Testing & Screen-Sharing Verification Guide

Because Android OEMs differ significantly in `MediaProjection`, background foreground services, speech engines, and battery killers, **unit tests alone do not prove hardware features work**. Follow this checklist on at least one physical Android phone and record results in `CHANGELOG.md`.

## 1. Installing the Debug APK

### Via USB (`adb`)
```bash
adb devices -l
adb install -r app/build/outputs/apk/debug/app-debug.apk
```
### Via GitHub Actions (No PC required)
1. Open your GitHub repository → **Actions** → latest **Android CI & Debug APK** run.
2. Download the **`friday-debug-apk`** artifact and unzip `app-debug.apk` on your phone.
3. Install with Android "Install unknown apps" enabled for your file manager/browser.

---

## 2. Screen-Sharing (`MediaProjection`) Crash Verification Protocol

A screen-sharing crash was reported in a prior unrelated APK with no stack trace. Verify our clean-room `FridayProjectionService` explicitly on hardware:

### Before starting capture, begin `adb logcat` recording:
```bash
adb logcat -c
adb logcat -v time AndroidRuntime:E FridayProjectionService:V MediaProjection:V MediaProjectionManagerService:V *:S > friday_vision_logcat.txt
```

### Test sequence on physical phone:
1. Open FRIDAY → HUD tab → tap **Screen Vision**.
2. On Android 13+, verify the notification permission prompt appears first (required so the ongoing Stop notification is visible).
3. On Android 14+, test **both** consent options in the system dialog:
   - *Share a single app*
   - *Share entire screen*
4. Verify the green **LIVE SCREEN VISION (RAM ONLY)** bar appears with a thumbnail preview and a persistent Android notification showing **Stop Screen Share**.
5. Switch to another app (e.g., Settings or Browser), wait 3 seconds, return to FRIDAY, and verify the preview updated cleanly without shearing or crash.
6. Test **all 3 teardown paths**:
   - Tap **Stop** inside FRIDAY's HUD bar.
   - Tap **Stop Screen Share** inside the Android notification shade.
   - Start a second session immediately afterward to verify Android 14+ single-use consent prompts freshly (and never crashes by reusing an expired token).
7. Also export FRIDAY's built-in diagnostic bundle via **Settings → Diagnostics → Export / Share Logs** and attach both files if any crash occurs.

---

## 3. Core Feature & Fallback Checklist

| Area | What to Verify on Device | Expected Result |
| :--- | :--- | :--- |
| Offline local tools | Without entering any API key, ask: `"Set a timer for 1 minute"`, `"Calculate (12 + 8) * 5"`, `"Remember my desk pin is 1234"`, `"What time is it"` | Works immediately offline; general questions honestly prompt you to add a key in Settings |
| AI Provider (Gemini) | Enter Gemini API key in Settings → tap **Test Connection** → tap **Fetch Models** → ask a general question | Key saved encrypted; real grounded response shown with model badge |
| Confirmation gate | Ask FRIDAY to draft an SMS or wipe memory | Confirmation dialog MUST appear; tapping Cancel performs no action |
| Voice & Visualizer | Tap glowing cyan 5-bar orb, grant `RECORD_AUDIO`, speak a request | Bars react to voice amplitude; reply displays captions and speaks via selected TTS voice; tapping orb mid-speech stops TTS |
| Camera Vision | Tap **Camera**, grant `CAMERA`, take a snapshot, ask `"What is in this photo?"` | Thumbnail appears (RAM only); Gemini/OpenAI analyzes image accurately |
| World Monitor | Opt in to **World RSS Feeds** + **Weather** → tap Sync | Real headlines & Open-Meteo temperature load with zero API keys |
| Notifications | Opt in → open Android Notification Access → send yourself a test SMS containing `"Your verification code is 123456"` | Appears in FRIDAY with `[REDACTED_CODE]` replacing digits |
| Quick Settings & Widget | Add FRIDAY tile to Quick Settings shade & widget to Home screen | Both launch FRIDAY HUD cleanly |

---

## 4. Supported Android Versions & Device-Specific Limits

- **Minimum supported version:** Android 8.0 Oreo (API 26)
- **Tested target compilation:** Android 16 (API 36), forward-compatible with Android 17 (API 37)
- **Known device/OEM limits:**
  - **De-Googled / Huawei / AOSP ROMs without Speech Services:** `SpeechRecognizer` is detected as absent; voice capture disables gracefully while typing, tools, vision, and AI remain fully usable.
  - **Xiaomi (MIUI/HyperOS), Samsung One UI, Oppo/OnePlus/Realme, Huawei:** Aggressive OEM battery optimization may kill background foreground services (`FridayProjectionService` or wake-word listening). Fix: Android Settings → Apps → FRIDAY → Battery → **Unrestricted**.
  - **Tablets / Wi-Fi-only devices:** `draft_sms`, `draft_call`, and `toggle_flashlight` auto-disable via `DeviceCapabilitiesProbe` with clear reasons instead of crashing.
  - **Android 14+ (API 34+):** Android strictly enforces one-time `MediaProjection` consent per session; stopping screen share requires re-confirming the system dialog on next start.
