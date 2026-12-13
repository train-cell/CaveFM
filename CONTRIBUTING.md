# Contributing to CaveFM

Thank you for contributing to **CaveFM**! This repository follows strict scope, modularity, security, and **Skeptical TDD** standards.

## 1. Strict Scope Boundary

- **In Scope:** 100% self-contained Native Android APK (`app/` in Kotlin + Jetpack Compose + Material 3) with outbound-only HTTPS calls (Gemini, Spotify Web API, Open-Meteo, RSS).
- **Out of Scope:** External servers, scripts, third-party audio binaries, inbound LAN ports, copyrighted media blobs, or commercial ad injection. All humorous radio segments must remain strictly non-commercial satirical **parody comedy skits**.

## 2. Code Style & Modularity

- **File Size Budget:** Keep every Kotlin file focused and **under 300 LOC**.
- **Manual DI:** Wire dependencies explicitly in `di/AppContainer.kt` (no Hilt/KAPT).
- **Formatting:** Run `./gradlew :app:ktlintFormat` and verify `./gradlew :app:ktlintCheck` passes cleanly.
- **2026 Spotify Web API Compliance:** Never call deprecated endpoints (`/audio-features`, `/recommendations`, `/top-tracks`).

## 3. Skeptical TDD Protocol

Every change to engine logic, DSP math, networking, state machines, storage, telemetry, or ViewModels MUST follow **Red -> Green -> Refactor**:

1. **Red First:** Write failing behavioral/regression tests before implementing the fix or feature.
2. **Ban Mock-Mirrors:** Test real math on synthesized PCM buffers (Biquad attenuation, compressor continuity, `-1.5 dBFS` peak ceiling), real HTTP wire payloads via `MockWebServer`, real Room SQLite WAL queries, and real coroutine cancellation `finally` invariants.
3. **Mutation Sanity Audit:** Verify that intentionally breaking core invariants (cooldown timing, header-only auth, `abandonAudioFocus`, `Mutex` refresh guard, thermal threshold, look-ahead trigger) causes at least one unit test to fail.
4. **Zero Suppressions:** Never use `@Ignore` or weaken assertions to make a build green.

## 4. Pull Request Checklist

Before opening a PR, run the full local verification gate:

```bash
./scripts/verify_all.sh
```

Confirm:
- [ ] `./gradlew :app:ktlintCheck` passes with 0 violations.
- [ ] `./gradlew :app:testDebugUnitTest` passes 100% with 0 skipped tests.
- [ ] `./gradlew :app:lintDebug` passes with 0 errors.
- [ ] `./gradlew :app:assembleDebug` succeeds cleanly.
- [ ] Security, ToS, trademark, and scope hygiene scans report 0 violations.
