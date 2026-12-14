<div align="center">

# 📻 CaveFM — 108.8 Underground

**24/7 Autonomous Underground AI Radio Station — 100% Self-Contained Native Android App**
*Kotlin · Jetpack Compose · Material 3 · Pure-Kotlin Broadcast DSP · Gemini LLM & Native Audio TTS · Spotify PKCE*

[![CI](https://github.com/train-cell/CaveFM/actions/workflows/ci.yml/badge.svg)](https://github.com/train-cell/CaveFM/actions/workflows/ci.yml)
[![Android](https://img.shields.io/badge/Android-8.0%2B%20(API%2026%2B)-3DDC84?logo=android&logoColor=white)](https://developer.android.com)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.2-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?logo=jetpackcompose&logoColor=white)](https://developer.android.com/compose)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

</div>

---

> **Works on ANY Android 8.0+ (API 26+) device** — Pixel, Samsung, Xiaomi, OnePlus, Motorola, or any spare phone/tablet sitting in a drawer. Turn it into an always-on, zero-server home AI radio station paired to your Bluetooth speaker. *(Reference 24/7 soak-test device: Samsung Galaxy S22, Android 16.)*
>
> **Disclaimer:** *CaveFM is an independent open-source project licensed under MIT. It is not affiliated with, endorsed by, or sponsored by Spotify, Google, Samsung, Amazon, or Rockstar Games. All trademarks belong to their respective owners.*
>
> **Personal Use Notice:** CaveFM is strictly designed for **personal, local, in-home playback** on your own speaker. Do **not** rebroadcast Spotify audio publicly, over FM transmitters, or on internet streams.

---

## ✨ Why CaveFM?

Most "AI radio" experiments require a desktop server, Python scripts, FFmpeg, Icecast, or brittle webhooks. **CaveFM packs the entire broadcast studio into one native Android APK** with zero external binaries, zero desktop hosts, and zero inbound network ports.

- **Works Screen-Off 24/7:** Runs as a `mediaPlayback` Foreground Service with `PARTIAL_WAKE_LOCK`, `ACTION_AUDIO_BECOMING_NOISY` Bluetooth guard, and optional auto-start on boot.
- **Zero Dead Air Look-Ahead Engine:** Tracks Spotify playback progress, triggers pre-generation at `65%` (configurable `50–85%`), masters voice breaks into `cacheDir/breaks/`, and fires seamlessly on track transitions — falling back to pre-rendered offline clips if Wi-Fi drops or quotas exhaust.
- **Pure-Kotlin Broadcast Studio DSP:** Real-time RBJ Biquad EQ, broadcast compressor, soft clipper, `-1.5 dBFS` brickwall limiter, 6 studio FX presets (`FM_BROADCAST`, `PIRATE_GRITTY`, `LATE_NIGHT_INTIMATE`, `CLEAN_STUDIO`, `STINGER_CAVE_FX`, `TELEPHONE_CALLER`), sidechain bed ducking, and procedural SFX synthesis (`static_click`, `tuning_sweep`, `sub_drop`).
- **BYOK Gemini LLM + Native Audio TTS:** Auto-discovers available free Google Gemini & Gemma models, supports multi-key rotation & instant failover without ping-pong loops, uses structured `speechMetadata` on Gemini 3.8 TTS so prompts are never read aloud, and supports 1-speaker & 2-speaker (`DJ` + `CALLER`) skits.
- **Customizable AI Personas & Live System Prompts:** Edit a global **Live AI System Prompt** for the whole station plus per-DJ **System Prompts**, **Voice Director's Notes**, shifts, voices, FX presets, and language (`EL`, `EN`, `BILINGUAL`).
- **Native Spotify OAuth2 PKCE (`S256`):** 1-tap **Connect (App)** native handoff directly to the installed Spotify app (plus Browser fallback), 2026-compliant Spotify Web API client, **Playlists + ♥ Liked Songs** with HTTPS cover art via Coil 3 OkHttp, shift playlist auto-switching, and live track dedications.
- **Security by Default:** Android Keystore `AES-256-GCM` credential vault, header-only `x-goog-api-key` auth, `allowBackup="false"`, `usesCleartextTraffic="false"`, zero secrets in exports, and secret-redacting live **Debug Logs** & Prometheus diagnostics.

---

## 🏗️ Architecture

```text
Any Android 8.0+ Phone / Tablet (Standalone 24/7 Host)
├── Spotify Android App (Personal Music Feed)
├── Android OS Audio Mixer (AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK -> smooth talkover ducking)
└── CaveFM Native APK (com.cavefm)
    ├── Jetpack Compose M3 Studio Console + AMOLED Burn-In-Protected Kiosk Mode
    ├── 24/7 ForegroundService (mediaPlayback + PARTIAL_WAKE_LOCK + Becoming-Noisy guard)
    ├── Look-Ahead RadioDirector (Format Clock + 65% Pre-Gen + Offline Fallback Safety)
    ├── BYOK GeminiRouter (Auto-Discovered Free Gemini/Gemma Cascade + Multi-Key Failover)
    ├── Gemini Native Audio TTS (Structured speechMetadata, Zero Prompt-Leak, 1 & 2 Speaker)
    ├── Pure-Kotlin Broadcast DSP (RBJ Biquads, Compressor, Soft Clipper, -1.5 dBFS Limiter, SFX)
    ├── Spotify OAuth2 PKCE (Native In-App SSO + Browser Fallback, 2026 Playlists & Liked Songs)
    ├── Live ContextEngine (Timezone Clock, Open-Meteo Weather, Deduped RSS Headlines)
    ├── TelemetryCollector + 42°C Thermal Hysteresis Probe + Redacted Prometheus/JSON Export
    └── Room SQLite WAL (6 Tables, 30-Day Pruning) + AndroidKeyStore AES-256-GCM Vault
```

---

## 📱 Five Studio Screens + Full-Screen Kiosk

| Screen | What You Can Do |
|---|---|
| **On Air + Kiosk** | Transport (`START`/`STOP`), mirrored cave-pool **Live Signal** reactive to both DJ mic & Spotify music, 250 ms smooth progress bar with 65% pre-gen tick, DJ override strip, instant Studio Deck (`Force Break`, `Stinger`, `Skit`), 240-char Listener Shoutouts, and AMOLED Kiosk Mode (single-line pulsing phase pill, 180 dp cover art, ±6 dp burn-in drift). |
| **Playlists** | Browse all Spotify playlists + **♥ Liked Songs** with HTTPS artwork, 1-tap playback, assign playlists to DJ shifts, and search tracks to queue & dedicate on air. |
| **Studio** | Full broadcaster CRUD (`+ New DJ`), editable **DJ System Prompt** & **Voice Director's Note**, 1-tap live **Test Voice** audition, and in-app **Asset Factory** (3 procedural SFX, 15 stingers, 10 non-commercial satirical parody skits, 10 offline fallbacks). |
| **Logs** | Filterable Room-backed broadcast transcripts with split LLM/TTS/DSP latencies & cached WAV replay, plus live redacted **Debug Logs** ring buffer and 1-tap share. |
| **System** | Device battery/thermal monitor (`42°C` warning / `45°C` critical), Zero-Dead-Air SLA %, latency percentiles, Keystore BYOK vault, live key verifier, global **Live AI System Prompt**, Format Clock & model cascade editor, zero-secret JSON export/import, and Prometheus diagnostics. |

### Default Broadcaster Roster (100% Editable)

| DJ | Shift | Voice | FX Preset | Vibe |
|---|---|---|---|---|
| **Static** (*Ο Κυνικός*) | `07:00–15:00` | `Charon` | `FM_BROADCAST` | Razor-sharp morning/daytime deadpan cynic |
| **Vex** (*The Hype Man*) | `15:00–23:00` | `Puck` | `PIRATE_GRITTY` | High-voltage afternoon & prime-time pirate energy |
| **Echo** (*The Night Watcher*) | `23:00–07:00` | `Enceladus` | `LATE_NIGHT_INTIMATE` | Velvet late-night atmospheric storyteller |

---

## 🚀 Quick Start (5 Minutes)

### 1. Build & Install on Any Android 8.0+ Device
Requires **JDK 17+** and **Android SDK Command-Line Tools** (`compileSdk = 35`, `minSdk = 26`).

```bash
# Run full verification gate (ktlint, Skeptical TDD suite, Android Lint, APK build, security & LOC scans)
./scripts/verify_all.sh

# Install onto any USB-connected Android device (enable USB Debugging first)
./deploy/install_android.sh
```

### 2. Connect Your BYOK Credentials (In-App, Encrypted with Android Keystore)
1. **Google Gemini API (BYOK):**
   - Create an API key in [Google AI Studio](https://aistudio.google.com/).
   - Add your key (plus optional backup key for seamless rotation) in **System → Encrypted Credentials** and tap **Verify Keys Now** to auto-discover available free Gemini & Gemma models.
2. **Spotify (Personal Premium, PKCE — Zero Client Secret):**
   - Create an app in the [Spotify Developer Dashboard](https://developer.spotify.com/dashboard) with **Web API** enabled.
   - Add Redirect URI: `cavefm://spotify-callback` (and add your Spotify account email under **User Management** while in Development Mode).
   - Paste only your **Client ID** in **System → Encrypted Credentials** and tap **Connect (App)** *(authorizes directly via the installed Spotify app, or use **Browser** as fallback)*.

### 3. Build Studio Assets & Go Live
- Open **Studio → Build Missing** to render the local offline jingles, parody skits, and fallback clips once.
- Open **Playlists** to assign playlists to shifts or launch playback.
- Pair your Bluetooth speaker, open **On Air**, tap **START**, and lock the screen!

---

## 🔋 Optional: Dedicated 24/7 Android Appliance Setup

Repurposing a spare phone to run CaveFM 24/7? Connect via USB once and run:

```bash
./deploy/android_preflight_check.sh   # Audit battery, thermal, Doze & Bluetooth A2DP
./deploy/configure_android_24x7.sh    # Apply 24/7 battery cap, OLED protection, silent chimes & Doze whitelist
./deploy/android_logcat.sh            # Stream redacted CaveFM logs
```

**Recommended hardware habits (all Android OEMs):**
1. **Battery Protection:** Cap charging at **80%** (Samsung *Maximum Battery Protection*, Pixel *Charging Optimization*, or LineageOS/OEM limit) and power via a cool **5W–10W slow charger**.
2. **Unrestricted Background:** Set both **CaveFM** and **Spotify** to **Battery → Unrestricted** (disable OEM deep-sleep killers).
3. **Screen Off:** Outside Kiosk Mode, lock the screen — `CaveFmService` runs continuously in the background while keeping OLED & thermal load minimal.

---

## 🧪 Verification & Quality Gates

Every PR and release is checked locally and in [GitHub Actions CI](.github/workflows/ci.yml):
- `ktlintCheck` — 0 formatting violations
- `testDebugUnitTest` — **100+ Skeptical TDD unit & integration tests** (real DSP math, MockWebServer HTTP/PKCE/failover wire tests, Room SQLite WAL, coroutine cancellation invariants)
- `lintDebug` — 0 lint errors
- Security, Spotify 2026 endpoint compliance, ToS, trademark, and strict `< 300 LOC` modular file cap scans

See [CONTRIBUTING.md](CONTRIBUTING.md) and [SECURITY.md](SECURITY.md) for engineering standards and vulnerability reporting.

## 📄 License

MIT License — see [LICENSE](LICENSE).
