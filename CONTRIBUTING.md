# Contributing to CaveFM

Thank you for contributing to **CaveFM**! This repository follows strict modularity, privacy-by-default, offline-first design, and **Skeptical TDD** standards.

Please read our [Code of Conduct](CODE_OF_CONDUCT.md) and [Security Policy](SECURITY.md) before submitting issues or pull requests.

## 1. Scope & Architecture

- **Core App:** 100% self-contained Native Android APK (`app/` in Kotlin + Jetpack Compose Material 3, API 26–35, JDK 17).
- **Privacy & Offline Defaults:** Metadata sharing (`allowSourceMetadataToAi`), Listening History, ICY Local Fallback, Local LAN AI (`OpenAiCompat*`), LAN Prometheus metrics (`:10880`), Couch Remote (`:10881`), Outbound Webhooks, NotificationListener, and local Intent Automation are **strictly OFF by default** and require explicit user opt-in.
- **Out of Scope:** External helper daemons, Termux/FFmpeg wrappers, copyrighted media blobs, commercial ad injection (humorous skits must remain non-commercial satirical **parody comedy skits**), or telemetry containing PII/secrets.
- See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md), [docs/adr/](docs/adr/), and [docs/CaveFM-42-Status.md](docs/CaveFM-42-Status.md) before making structural changes.

## 2. Code Style & Modularity

- **File Size Budget:** Every `.kt` file under `app/src/` (both `main/` and `test/`) MUST stay **strictly under 300 LOC** (enforced by `./scripts/verify_all.sh` and CI).
- **Manual DI:** Wire dependencies in `di/StorageGraph.kt`, `di/AiGraph.kt`, or `di/RadioGraph.kt` (no Hilt/KAPT).
- **Formatting:** Run `./gradlew :app:ktlintFormat` and verify `./gradlew :app:ktlintCheck` passes with 0 violations.
- **Room Schemas:** Never mutate an already released JSON file in `app/schemas/` (`1.json`, `2.json`, `3.json`). Increment DB version, add an explicit `Migration`, and cover it in `CaveFmDatabaseTest`.

## 3. First-Contribution Recipes (Zero Device & Zero Paid API Required)

All recipes below run purely on JVM with Gradle — no Android phone, no Gemini key, and no Spotify account needed:

### Recipe A — Add a New Radio Segment Type
1. Add the enum value in `app/src/main/java/com/cavefm/domain/model/Persona.kt` (enum `SegmentType`, and localized label mapping in `app/src/main/java/com/cavefm/ui/screens/AirContent.kt`).
2. Add cadence rules in `app/src/main/java/com/cavefm/radio/FormatClock.kt` and rehearsal explanation in `app/src/main/java/com/cavefm/radio/StudioTools.kt`.
3. Add a deterministic test in `app/src/test/java/com/cavefm/radio/FormatClockAndDirectorTest.kt` and run:
   ```bash
   ./gradlew :app:testDebugUnitTest --tests 'com.cavefm.radio.FormatClockAndDirectorTest' --console=plain
   ```

### Recipe B — Add a New Pure-Kotlin DSP Preset
1. Add the preset enum entry to `FxPreset` in `app/src/main/java/com/cavefm/domain/model/StationConfig.kt`.
2. Implement the in-place processing chain in `app/src/main/java/com/cavefm/audio/dsp/BroadcastDspChain.kt` (keep peak `<= -1.5 dBFS` and finite outputs).
3. Verify attenuation, loudness ceiling, and finite bounds on synthesized sine PCM in `app/src/test/java/com/cavefm/audio/dsp/BroadcastDspChainAndWavTest.kt`:
   ```bash
   ./gradlew :app:testDebugUnitTest --tests 'com.cavefm.audio.dsp.BroadcastDspChainAndWavTest' --console=plain
   ```

### Recipe C — Add or Refine a Greek / English UI String
1. Add the key to BOTH `app/src/main/res/values/console.xml` (English) and `app/src/main/res/values-el/console.xml` (Greek) so Android Lint `MissingTranslation` stays at 0 errors.
2. Reference it via `stringResource(R.string.<key>)` in Compose and render a fixture in `app/src/test/java/com/cavefm/ui/StationGalleryTest.kt`, `NavHostVisual42Test.kt`, or `NavHostMatrix42Test.kt`.
3. Verify translations and visual rendering:
   ```bash
   ./gradlew :app:lintDebug :app:testDebugUnitTest --tests 'com.cavefm.ui.StationGalleryTest' --console=plain
   ```

### Recipe D — Add a Community Station Pack
1. Copy one of the JSON packs in `station-packs/` (`athens.json`, `london.json`, `nyc.json`, `berlin.json`).
2. Keep it strictly free of personal URLs, API keys, coordinates, or copyrighted lyrics.
3. Validate parsing and import safety in `StationPackManager` / `PrivacyAndImport42Test`.

### Reproducing Engine Incidents with Zero-PII Symbolic Replay
Use `SymbolicIncidentReplayer.replay(decision)` (`app/src/main/java/com/cavefm/radio/SymbolicIncidentReplayer.kt`) or drop a minimal symbolic JSON fixture (no user logs, no real track titles) into `IncidentReplayer.replay(...)` in `app/src/test/java/com/cavefm/radio/AssetManifestAndReplayTest.kt` to deterministically reproduce stale cues, repeats, mutes, output loss, or skips.

## 4. Skeptical TDD & Pull Request Checklist

Before opening a PR, run the single unified verification gate:

```bash
./scripts/verify_all.sh
./gradlew :app:assembleRelease --console=plain
```

Confirm:
- [ ] `./gradlew :app:ktlintCheck` passes with 0 violations.
- [ ] `./gradlew :app:testDebugUnitTest` passes 100% with 0 `@Ignore` / 0 skipped tests.
- [ ] `./gradlew :app:lintDebug` passes with 0 errors.
- [ ] `./gradlew :app:assembleDebug` and `./gradlew :app:assembleRelease` succeed.
- [ ] All `.kt` files under `app/src/` remain `< 300 LOC` and all hygiene/security scans pass.
- [ ] Any UI change was inspected visually across narrow (`320×640`), standard (`390×844`), landscape (`844×390`), tablet (`600×960`), and `2.0×` font scale in EL and EN.
