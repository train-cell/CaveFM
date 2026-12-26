<div align="center">

![CaveFM — 108.8 Underground](docs/art/cavefm-hero.png)

# 📻 CaveFM — 108.8 Underground

**Autonomous Local AI Radio Console — Native Android App**

*Kotlin · Jetpack Compose Material 3 · Pure-Kotlin Broadcast DSP · Offline-First & Privacy-by-Default*

[![CI](https://github.com/train-cell/CaveFM/actions/workflows/ci.yml/badge.svg)](https://github.com/train-cell/CaveFM/actions/workflows/ci.yml)
[![Android](https://img.shields.io/badge/Android-8.0%2B%20(API%2026%2B)-3DDC84?logo=android&logoColor=white)](https://developer.android.com)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.2-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?logo=jetpackcompose&logoColor=white)](https://developer.android.com/compose)
[![Tests](https://img.shields.io/badge/Tests-291%20passing%20(67%20suites)-38D39F)](docs/CaveFM-42-Status.md)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

*Vector source artwork: [docs/art/cavefm-hero.svg](docs/art/cavefm-hero.svg) · Full 42-ID Audit & Feature Matrix: [docs/CaveFM-42-Status.md](docs/CaveFM-42-Status.md)*

</div>

---

> **Personal Use & Trademark Notice:** *CaveFM is an independent open-source MIT project not affiliated with, endorsed by, or sponsored by Spotify, Google, Samsung, Amazon, or Rockstar Games. Strictly intended for personal, local, in-home playback on your own speaker — do not publicly rebroadcast third-party music streams.*

---

## 🎯 Start Offline in 60 Seconds

| Mode | Account Needed | Internet Needed | What Works Out of the Box |
|---|---|---|---|
| **1. 60-Second Instant Demo** | None | None | Offline procedural synth loop + 3 original station signatures + live countdown & full On Air / Kiosk preview. |
| **2. Local Offline Broadcast** | None | None (Airplane Mode) | Local SAF audio folder (`MP3`/`FLAC`/`OGG`/`WAV`), Play Next queue, Smart Shuffle, Lock-Screen `MediaSession`, pre-rendered clips, local Room telemetry & Hall of Fame. |
| **3. Local LAN AI (Opt-In)** | None | LAN Wi-Fi only | OpenAI-compatible `/v1/chat/completions` & `/v1/audio/speech` on your home server, optional cloud failover. |
| **4. Cloud BYOK + Spotify** | Google AI Studio + Spotify Premium | Internet | Live Gemini/Gemma scripts & Native Audio TTS + Spotify PKCE (`S256`) Playlists, Liked Songs & Dedications. |

---

## 🖼️ Interface Gallery

| Live On Air (Listener Mode) | 60s Offline Demo (Producer Deck) | Tablet Living Room Kiosk (3 m Skin 04) |
| :---: | :---: | :---: |
| <img src="docs/evidence/after/live.png" width="240" alt="Live On Air" /> | <img src="docs/evidence/after/demoDeck.png" width="240" alt="Offline Demo Deck" /> | <img src="docs/evidence/after/tablet_kiosk_living_room.png" width="240" alt="Living Room Kiosk" /> |

| Studio & Shift Schedule | Lists, Local SAF Library & History | Compact 320 dp (English Locale) |
| :---: | :---: | :---: |
| <img src="docs/evidence/after/Studio.png" width="240" alt="Studio Schedule" /> | <img src="docs/evidence/after/Playlists.png" width="240" alt="Lists and Local Library" /> | <img src="docs/evidence/after/compact_320_en.png" width="240" alt="Compact English On Air" /> |

---

## ✨ Key Capabilities

### Listener Experience & Living-Room Controls
- **Listener & Producer Modes:** Opens in a clean **Listener** console by default with a 1-tap toggle to the full **Producer** deck, 1-tap Shoutouts, honest **Prev · Now · Next** strip (separating known next tracks from armed DJ break estimates), and up to 3 customizable quick shortcuts per view.
- **4 AMOLED Kiosk Skins + Private Screen:** Swipe or tap between *Studio Monitor*, *Pirate FM Analog Dial*, *Pure Vinyl*, and the high-contrast **04 · Living Room** distance skin (`● ON AIR`, 44 sp title, output line). Enable **Private Screen** to strip personal dedications and transcripts from both visuals and TalkBack while keeping approved audio audible.
- **Whole-Track Music-Only Mode & Favorite Sources:** Mute DJ voice for **1, 3, or 5 full tracks** (starting from the next full track when toggled mid-song) and switch between saved **Favorite Sources** right from On Air with pre-switch safety checks and 1-tap Undo.
- **Bilingual Greek & English UI (`EL` / `EN`):** Complete localization across Wizard, On Air, Classic View, Kiosk, Lists, Studio, Logs, and System Vault — independent of the DJ's spoken broadcast language.

### Music Sources & Local Playback
- **Local SAF Folder Library (Zero Spotify Required):** Always accessible in **Lists**, with search, **Play Next** queue, optional **Smart Shuffle** (artist & repeat cooldown), direct On Air folder recovery if SAF access is revoked, and **`LOCAL_FOLDER`-only Lock-Screen `MediaSession`** with `VISIBILITY_PRIVATE` title hiding.
- **Optional Local Listening History:** Strictly **OFF by default**; when enabled, keeps 1/7/30 days locally in Room SQLite with search, stars, delete/clear, and local track replay.
- **Pluggable External Sources:** Spotify PKCE (`S256`), opt-in `MediaSession` track sensing (self-excluding `com.cavefm`), ICY Web Streams with monotonic active-time DJ cadence and optional 15 s **Local Folder Fallback**, plus the zero-network **60s Demo**.

### Studio Programming, Broadcast DSP v2 & AI Engine
- **Weekly Shows, Radio Columns & Listener Feedback:** Schedule named **Weekly Shows** (overnight wrap, minute-exact conflict checks, DST-safe occurrence keys, allowed-source filters), configure deterministic **Radio Columns** synced with the zero-call **Next-Hour Rehearsal Simulator**, and tap quick On Air reactions (*Liked / Shorter / Less Often*) to get explicit tuning suggestions with Undo.
- **Time-Windowed & Guest LAN Dedications:** Schedule dedications with `Today/Tomorrow` + `From/To HH:mm` windows and optional target tracks, or let guests on your private Wi-Fi submit text-only dedications via an independent revocable **Guest Token** (HTTP `403` on operator commands & `/api/voice`) with Studio moderation, editing, and separate AI consent.
- **Live Freestyle Sketches & Pure-Kotlin Broadcast DSP v2:** Zero-allocation in-place EQ/compressor/limiter (**unconditional `<= -1.5 dBFS` ceiling**), `5.5–8 kHz` dynamic de-esser, `48 kHz` stereo upmix with `12 ms` Haas night ambience, 3 procedural talkover beds, per-DJ shift signatures, split-channel `CALLER_BIT` telephone FX, and **per-output voice & music-ducking profiles** (`headphones` / `speaker` / `bluetooth`) with spoken preview.
- **Hardened Look-Ahead Broadcast Engine:** `breakId`-fenced render & playback separation, loading-state transition tracker (`A → B/loading → B/playing`), transactional Room commit + shoutout consume ONLY after confirmed playback, Bluetooth output-loss freeze that never overrides user pause, and `LivePlaybackPriorityGate`.

### Privacy, Strict Offline Mode & Home-Lab Observability
- **Privacy by Default & Strict Offline Mode:** Fresh installs default `allowSourceMetadataToAi = false` (`MetadataPrivacyGate` with mid-flight revocation cancellation). Turning on **Strict Offline Mode** (`offlineStrict`) persists across restarts, immediately halts active ICY/LAN/pre-gen activity, and blocks all external AI, Spotify, ICY, RSS, weather/geocoding, Coil covers, webhooks, and LAN servers — paired with a zero-call **Offline Readiness Rehearsal** check.
- **Zero-Call Production Cost Preview:** Both the Onboarding Starter Pack and Studio Asset Factory open a unified **0-call preview** showing ready vs new clips, real `SynthesisBudget` balance, protected night reserve, packet caps (`5 / 12 / All`), and optional per-unit cost estimation.
- **"Why Didn't the DJ Speak?" Timeline & Symbolic Replay:** Inspect every skipped, suppressed, or failed break decision (including pre-`breakId` blocks like Quiet, `output_lost`, `voice_budget`, `queue_changed`, `telemetry_gap`) from On Air, Health, or Logs, export a redacted report, or run zero-PII deterministic **Symbolic Replay** (`SymbolicIncidentReplayer`).
- **Opt-In Home-Lab Bridges (ALL OFF by Default):** 3-Tab **System Cockpit** (`Health` · `Vault` · `Tuning`), unified `SourceReadiness`, nearest-rank `p95` latencies, separated fallback `prepared / aired / cancelled` metrics, **LAN Prometheus (`:10880`)** + bundled `deploy/grafana/cavefm-dashboard.json`, **5 m Outbound Webhook**, **LAN Couch Remote (`:10881`)** with QR pairing & idempotent requests, Automation Intents, Quick Settings Tile, and Home-Screen Widget.

---

## 🏗️ Architecture & Verification Evidence

See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md), [docs/adr/](docs/adr/), and [docs/CaveFM-42-Status.md](docs/CaveFM-42-Status.md) for module boundaries, Room v3 schemas, and full requirement traceability.

### Automated JVM / Robolectric Suite (`./scripts/verify_all.sh`)
- **`ktlintCheck`**: 0 violations.
- **`testDebugUnitTest`**: **291 automated tests across 67 test classes** (0 failures, 0 skipped) covering DSP math & true-peak/LUFS metering, all MockWebServer HTTP/PKCE/LAN-AI/webhook wire suites, Room `v1 → v2 → v3` migrations from real exported schemas (`1.json`, `2.json`, `3.json`), 24-hour virtual-clock endurance soak (`Soak24h42Test`), privacy & `offlineStrict` isolation, localhost Couch Remote & Guest token security, zero-PII `SymbolicIncidentReplayer`, Compose semantics parity, and root `CaveFmNavHost` visual renders (`320×640`, `360×800`, `390×844`, `844×390`, `600×960`, font scales `1.0–2.0`, EL & EN).
- **`lintDebug`**: 0 errors (0 `MissingTranslation`).
- **`assembleDebug` & minified R8 `assembleRelease`**: Both build cleanly.
- **Modularity & Hygiene Gates**: Strictly `< 300 LOC` per `.kt` file across `app/src/` (main & test) and zero secret/endpoint/trademark leaks.

### Physical Device Observations
- Baseline v1.0.0 completed an 8h12m screen-off soak on a reference Galaxy S22 (Android 16) with `0 crashes`, `19.8°C–23.9°C`, and `167 MB PSS`.
- Hardware-only checks (TalkBack on Android, physical Bluetooth speaker disconnect/reconnect, 2-device private Wi-Fi Couch Remote / Guest browser test, physical lock-screen media keys, 3 m tablet Kiosk legibility, and live headphones ↔ speaker ↔ BT switching) are tracked transparently as pending hardware validation in [docs/CaveFM-42-Status.md](docs/CaveFM-42-Status.md).

---

## 🚀 Build & Run

Requires **JDK 17+** and **Android SDK Command-Line Tools** (`compileSdk = 35`, `minSdk = 26`).

```bash
# 1. Run full local verification gate (same script used by GitHub Actions CI)
./scripts/verify_all.sh

# 2. Build minified release APK
./gradlew :app:assembleRelease --console=plain

# 3. Install debug APK onto a USB-connected Android device
./deploy/install_android.sh
```

### Dedicated Appliance Hardening (Optional)
Preview changes safely with `--dry-run` and back up your device defaults first:

```bash
./deploy/configure_android_24x7.sh --dry-run
./deploy/configure_android_24x7.sh --device <serial> --backup device_backup.txt
# Roll back anytime:
./deploy/configure_android_24x7.sh --device <serial> --restore device_backup.txt
# Record a session-stamped soak CSV:
./scripts/soak_monitor.sh --device <serial>
```

---

## 🤝 Contributing, Security & License

- **License:** [MIT License](LICENSE)
- **Contributing Guide & Zero-API First-Contribution Recipes:** [CONTRIBUTING.md](CONTRIBUTING.md)
- **Code of Conduct:** [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md)
- **Security & Privacy Policy:** [SECURITY.md](SECURITY.md)
- **Changelog:** [CHANGELOG.md](CHANGELOG.md)
- **Community Station Packs:** [station-packs/](station-packs/) (`athens.json`, `london.json`, `nyc.json`, `berlin.json`)
