<div align="center">

# 📻 CaveFM — 108.8 Underground

**Autonomous Local AI Radio Console — Native Android App**
*Kotlin · Jetpack Compose Material 3 · Pure-Kotlin Broadcast DSP · Pluggable Music & AI Sources*

[![CI](https://github.com/train-cell/CaveFM/actions/workflows/ci.yml/badge.svg)](https://github.com/train-cell/CaveFM/actions/workflows/ci.yml)
[![Android](https://img.shields.io/badge/Android-8.0%2B%20(API%2026%2B)-3DDC84?logo=android&logoColor=white)](https://developer.android.com)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.2-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?logo=jetpackcompose&logoColor=white)](https://developer.android.com/compose)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

</div>

---

> **Personal Use & Trademark Notice:** *CaveFM is an independent open-source MIT project not affiliated with, endorsed by, or sponsored by Spotify, Google, Samsung, Amazon, or Rockstar Games. Strictly intended for personal, local, in-home playback on your own speaker — do not publicly rebroadcast third-party music streams.*

---

## 🎯 Requirements Matrix (Start Offline in 60 Seconds)

| Mode | Account Needed | Internet Needed | What Works Out of the Box |
|---|---|---|---|
| **1. 60-Second Instant Demo** | None | None | Offline procedural synth loop + 3 original station signatures + full On Air / Kiosk transition preview. |
| **2. Local Offline Broadcast** | None | None (Airplane Mode) | Local SAF audio folder (`MP3`/`FLAC`/`OGG`/`WAV`) + pre-rendered offline clips + local Room telemetry & Hall of Fame. |
| **3. Local LAN AI (Opt-In)** | None | LAN Wi-Fi only | OpenAI-compatible `/v1/chat/completions` & `/v1/audio/speech` on your home server, optional cloud failover. |
| **4. Cloud BYOK + Spotify** | Google AI Studio + Spotify Premium | Internet | Live Gemini/Gemma scripts & Native Audio TTS + Spotify PKCE (`S256`) Playlists, Liked Songs & Dedications. |

---

## 🎙️ Live sketches and music controls

Start the station, select **Vex** on the On Air console and tap **Skit** or **Stinger**. The default Vex still uses Puck and the existing delivery notes and effects. The active DJ writes a new take through the configured AI provider. A skit pairs a rotating premise with an optional prop. Short station drops get a 14-word limit. A repeated opening gets one rewrite. New default skit spacing is six tracks. Presets and explicit cadence settings can change this.

**System → Tuning → Freestyle** switches between live generation first and saved clips first. Live generation can consume additional model and speech quota. If generation fails, CaveFM tries a matching stored clip, then the offline library. Generate the assets in Studio before going offline. The 60-second demo stays prerecorded.

**On Air**, **Classic** and the **Kiosk** controls support previous, play/pause, next, shuffle and repeat for Spotify and local folders. Local repeat switches between one track and the folder. Spotify reflects the active player's modes. Skip Break ends the DJ segment separately. MediaSession monitoring, ICY streams and the demo have no track controls.

## ✨ Key Capabilities

- **Try Before Configuring (`OnboardingWizard` + `DemoMusicSource`):** Launch the **60s Offline Demo** directly from first run or On Air with zero keys, zero accounts, and zero network traffic.
- **Pluggable Music Sources with Metadata Privacy Gate:** Choose between **Local SAF Folder**, **MediaSession** (opt-in `<50ms` track sensing for YouTube Music / Apple Music / Poweramp / Tidal), **Spotify PKCE**, **ICY Web Streams**, or **Demo**. Disable *"Share track metadata with AI"* to guarantee local track titles never enter external prompts.
- **Hardened Look-Ahead Broadcast Engine:** `breakId`-fenced render & playback separation, transactional Room commit + shoutout consume ONLY after confirmed playback success, Bluetooth output-loss voice freeze (`ACTION_AUDIO_BECOMING_NOISY`), and `LivePlaybackPriorityGate` so auditions never talk over live voice.
- **Pure-Kotlin Broadcast DSP v2:** Zero-allocation in-place EQ/compressor/limiter (`-1.5 dBFS` ceiling), dynamic `5.5–8 kHz` de-esser, `48 kHz` stereo upmix with `12 ms` Haas night ambience, 3 procedural musical talkover beds, per-DJ shift signatures, and true split-channel `CALLER_BIT` telephone filtering.
- **DJ Memory & Studio Producer Tools:** 24-hour Shift Map with gap/overlap detection, deterministic **Next-Hour Rehearsal Simulator** (0 API calls), A/B audition with dry-PCM reuse, 3-tier DJ memory + motif cooldown + TTS-only pronunciation dictionary, 30-min voice-seconds budget, 5 atomic **Mood Presets** with Undo, Sleep Timer / Quiet Hours / 08:30 Morning Drop, and 4 community `station-packs/` (Athens, London, NYC, Berlin).
- **Home-Lab Observability & Opt-In Bridges (ALL OFF by Default):**
  - 3-Tab **System Cockpit** (`Health` · `Vault` · `Tuning`), gap-aware 24h/7d sparklines, Liveness vs Readiness matrix, interactive **Station Doctor**, overnight shift report, and local Weekly Wrapped.
  - **Opt-In LAN Prometheus (`:10880`)** with Bearer auth + ready-to-import `deploy/grafana/cavefm-dashboard.json`.
  - **Opt-In Outbound 5m Webhook** (no inbound ports required).
  - **Opt-In LAN Couch Remote (`:10881`)** with revocable QR pairing tokens, payload/rate limits & consent-gated 5–10s Voice Call-Ins.
  - **Opt-In Local Automation Intents** (`com.cavefm.ACTION_*`), Quick Settings Tile & Home-Screen Widget.

To disable any opt-in integration, toggle its chip OFF in **System → Tuning → Home-Lab Opt-In Integrations**; LAN sockets close immediately and tokens can be revoked/cleared in **System → Vault**.

---

## 🏗️ Architecture & Verification Evidence

See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) and [docs/adr/](docs/adr/) for module boundaries and design decisions.

### Verified in Automated JVM/Robolectric Suite (`./scripts/verify_all.sh`)
- `ktlintCheck`: 0 violations.
- `testDebugUnitTest`: **188 automated tests** (0 failures, 0 skipped) covering DSP math & true peak/LUFS metering, MockWebServer HTTP/PKCE/LAN-AI/webhook wire tests, Room `v1 -> v2` migration from real exported schemas, break-delivery failure/cancellation scenarios (`01`–`08`), Compose semantics callback parity across screens, and 6-group JVM visual renders (`360×800`, `844×390`, `600×960`, font scales `1.0–2.0`).
- `lintDebug`: 0 errors.
- `assembleDebug` + minified R8 `assembleRelease` build cleanly.
- Modular `<300 LOC` file cap and secret/endpoint/trademark hygiene scans pass.

### Physical Device Observations
- Baseline v1.0.0 completed an 8h12m screen-off soak on a reference Galaxy S22 (Android 16) with `0 crashes`, `19.8°C–23.9°C`, and `167 MB PSS`. Hardware verification of v2.0 Bluetooth routing, live 24h soak, and 3 m Kiosk legibility should be repeated on your target Android device before unattended 24/7 operation.

---

## 🚀 Build & Run

Requires **JDK 17+** and **Android SDK Command-Line Tools** (`compileSdk = 35`, `minSdk = 26`).

```bash
# 1. Run full local verification gate (same script used by GitHub Actions CI)
./scripts/verify_all.sh

# 2. Install debug APK onto a USB-connected Android device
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

## 📄 License & Contributing

MIT License — see [LICENSE](LICENSE), [CONTRIBUTING.md](CONTRIBUTING.md), [CHANGELOG.md](CHANGELOG.md), and [SECURITY.md](SECURITY.md).
