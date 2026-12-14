# CaveFM — 108.8 Underground

**24/7 Autonomous Underground AI Radio Station — 100% Self-Contained Native Android APK (Kotlin + Jetpack Compose + Material 3).**

> **Disclaimer:** *CaveFM is an independent open-source project licensed under MIT. It is not affiliated with, endorsed by, or sponsored by Amazon, Spotify, Google, or Rockstar Games. All trademarks belong to their respective owners.*
>
> **Personal Use Notice:** CaveFM is strictly designed for **personal, local, in-home playback** on your own Bluetooth speaker. Do **not** rebroadcast Spotify audio publicly, over FM transmitters, or on internet streams.

---

## Architecture Overview

CaveFM runs completely on a single Android phone (reference host: **Samsung Galaxy S22, 128 GB**, permanently powered via a slow 5W–10W charger) paired over Bluetooth A2DP to a speaker. Zero desktop servers, zero external binaries, zero inbound network ports.

```text
Samsung Galaxy S22 (Standalone 24/7 Host)
├── Spotify Android App (Personal Music Feed)
├── Android OS Audio Mixer (AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK -> ~20% talkover ducking)
└── CaveFM Native APK (com.cavefm)
    ├── Jetpack Compose M3 Studio UI + AMOLED Burn-In-Protected Kiosk Mode
    ├── 24/7 ForegroundService (mediaPlayback + PARTIAL_WAKE_LOCK + Becoming-Noisy guard)
    ├── Look-Ahead RadioDirector (Format Clock + 65% Pre-Gen + Offline Fallback Safety)
    ├── BYOK GeminiRouter (Auto-Discovered Free Gemini/Gemma Cascade + Multi-Key Failover)
    ├── Gemini Native Audio TTS (Structured speechMetadata, Zero Prompt-Leak, 1 & 2 Speaker)
    ├── Pure-Kotlin Broadcast DSP (RBJ Biquads, Compressor, Soft Clipper, -1.5 dBFS Limiter, SFX)
    ├── Spotify OAuth2 PKCE (Native In-App SSO + Browser Fallback, 2026 Playlists & Liked Songs)
    ├── Live ContextEngine (Europe/Athens Clock, Open-Meteo Weather, Deduped RSS Headlines)
    ├── TelemetryCollector + 42°C Thermal Hysteresis Probe + Redacted Prometheus/JSON Export
    └── Room SQLite WAL (6 Tables, 30-Day Pruning) + AndroidKeyStore AES-256-GCM Vault
```

## Key Features

- **Zero Dead Air Look-Ahead Engine:** Detects song progress at `65%`, pre-generates script + Gemini Native Audio TTS + pure-Kotlin Broadcast DSP mastering into `cacheDir/breaks/`, and fires instantly on track transition. Falls back seamlessly to pre-rendered offline clips on network outages or quota exhaustion.
- **Pure-Kotlin Broadcast Studio DSP:** 6 mastering presets (`FM_BROADCAST`, `PIRATE_GRITTY`, `LATE_NIGHT_INTIMATE`, `CLEAN_STUDIO`, `STINGER_CAVE_FX`, `TELEPHONE_CALLER`), sidechain bed ducking, procedural SFX (`static_click`, `tuning_sweep`, `sub_drop`), and RIFF WAV codec — processing 20 s of 24 kHz audio in milliseconds with zero native binary dependencies.
- **Native Android Talkover Ducking:** Uses `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` with guaranteed `try / finally` focus release and `AudioTrack` teardown (plus `ACTION_AUDIO_BECOMING_NOISY` Bluetooth disconnect protection).
- **Three Editable Shift Broadcasters (`Europe/Athens`):**
  - **Static** (*Ο Κυνικός*, `07:00–15:00`, `Charon`, `FM_BROADCAST`)
  - **Vex** (*The Hype Man*, `15:00–23:00`, `Puck`, `PIRATE_GRITTY`)
  - **Echo** (*The Night Watcher*, `23:00–07:00`, `Enceladus`, `LATE_NIGHT_INTIMATE`)
  - Fully editable in-app with `+ New DJ`, 1-tap live **Test Voice** audition, and an in-app **Studio Asset Factory** (3 procedural SFX, 15 stingers, 10 non-commercial satirical parody comedy skits, 10 offline fallbacks).
- **Five Native Screens + AMOLED Kiosk Mode:**
  1. **On-Air Console + Kiosk Mode** (transport, mirrored cave-pool Live Signal reactive to both DJ mic & Spotify music, 65% progress tick, DJ selector, instant deck, 240-char shoutouts, single-line pulsing studio beacon, 180 dp cover art, ±6 dp 60s AMOLED pixel-drift).
  2. **Playlists** (Spotify playlists + **♥ Liked Songs** with HTTPS cover art via Coil 3 OkHttp, 1-tap play, per-shift auto-switch assignment, track dedication search).
  3. **Studio** (broadcaster CRUD with editable **DJ System Prompt** & **Voice Director's Note**, 1-tap live **Test Voice** audition, Asset Factory progress & preview).
  4. **Logs** (filterable Room-backed broadcast transcripts with split latencies & cached WAV replay + live redacted **Debug Logs** ring buffer & share).
  5. **System & Telemetry** (S22 battery/thermal monitor with 42.0 °C hysteresis warning, Zero-Dead-Air SLA %, latency percentiles, encrypted Keystore credentials, live key verifier & free model discovery, global **Live AI System Prompt**, editable Format Clock/cascades, zero-secret JSON export/import, redacted Prometheus diagnostics share).

---

## Setup (BYOK Gemini & Spotify OAuth2 PKCE)

1. **Google Gemini API (BYOK):**
   - Generate a Gemini API key in Google AI Studio.
   - Add your primary key (and optional backup/paid-tier failover key) in **System -> Encrypted Credentials**.
   - Keys are encrypted at rest with Android Keystore `AES-256-GCM` and transmitted **exclusively** via the `x-goog-api-key` HTTP header.
2. **Spotify Developer Dashboard (Personal Premium):**
   - Create an app in the Spotify Developer Dashboard with Web API enabled.
   - Add Redirect URI: `cavefm://spotify-callback`.
   - Paste only the **Client ID** into **System -> Encrypted Credentials** and tap **Connect (App)** *(uses the account already logged into the Spotify Android app via OAuth2 PKCE `S256`, with a **Browser** fallback — no Client Secret is ever stored)*.

---

## Mandatory 24/7 Galaxy S22 Hardware Checklist

1. **Battery Longevity:** Settings -> Battery -> Battery protection -> **Maximum (80%)**, powered via a cool **5W–10W slow charger** (avoid 45W Super Fast charging continuously).
2. **Unrestricted Background Execution:** Settings -> Apps -> **CaveFM** and **Spotify** -> Battery -> **Unrestricted** (plus Settings -> Battery -> Background usage limits -> **Never auto sleeping apps**).
3. **Doze Exemption:** Tap **Doze Exemption** in CaveFM's **System** tab.
4. **Bluetooth Speaker:** Pair the S22 via Bluetooth A2DP with your speaker and verify Media Audio is enabled.
5. **Launch & Unplug:** Connect Spotify & Gemini key -> tap **Build Missing** in **Studio** -> assign shift playlists in **Playlists** -> tap **START** (and optionally **Kiosk Mode**) -> unplug USB for standalone 24/7 operation.

---

## Headless CLI Build, Test & Deploy

Requires JDK 17+ and Android SDK Command-Line Tools (`compileSdk = 35`, `minSdk = 26`).

```bash
# 1. Run ktlint, Skeptical TDD unit suite, Android Lint, APK build & hygiene scans
./scripts/verify_all.sh

# Or individually:
./gradlew :app:ktlintCheck --console=plain
./gradlew :app:testDebugUnitTest --console=plain
./gradlew :app:lintDebug --console=plain
./gradlew :app:assembleDebug --console=plain

# 2. Optional USB pre-flight audit, 24/7 appliance hardening & APK install on connected Galaxy S22
./deploy/s22_preflight_check.sh
./deploy/configure_s22_24x7.sh
./deploy/install_s22.sh
./deploy/s22_logcat.sh
```

## License

MIT License — see [LICENSE](LICENSE).
