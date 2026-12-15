# CaveFM Architecture

CaveFM is a 100% self-contained Native Android APK (Kotlin + Jetpack Compose Material 3, API 26–35, JDK 17) engineered as an autonomous home-lab AI radio appliance and open-source reference project.

## Core Pipeline

```mermaid
flowchart LR
  SRC["MusicSource SPI\n(Spotify / Local SAF / MediaSession / ICY / Demo)"] --> DIR["RadioDirector\n+ DirectorReducer"]
  DIR --> FC["FormatClock\n(persisted state)"]
  DIR --> CTX["ContextEngine\n(Clock, Weather, XXE-safe RSS/Atom, DJ Memory)"]
  DIR --> DEL["BreakDelivery\n(breakId-fenced async render + playback)"]
  DEL --> AI["AiProviderRegistry\n(Opt-in LAN OpenAI-compat -> Gemini Router)"]
  AI --> DSP["BroadcastDspChain + BroadcastDspV2\n(In-place EQ/Comp/De-esser/Haas/Beds)"]
  DSP --> WAV["Atomic WAV Cache\n+ AssetManifest SHA-256"]
  WAV --> PLAY["AndroidAudioPlayer\n+ LivePlaybackPriorityGate"]
  PLAY --> ROOM["Room SQLite WAL\n(v1->v2 migrated, StationLedger)"]
```

## Module Map (`app/src/main/java/com/cavefm/`)

| Package | Responsibility |
|---|---|
| `di/` | Manual DI sub-graphs (`StorageGraph`, `AiGraph`, `RadioGraph`) composed by thin `AppContainer` (zero Hilt/KAPT). |
| `radio/` | `RadioDirector`, pure `DirectorReducer`, `BreakDelivery` (fenced by `breakId`), `FormatClock`, `AssetFactory` + SHA-256 `AssetManifestStore`, `HourRehearsalSimulator`, `MoodMacroReducer`, `BroadcastScheduleController`. |
| `brain/` | `GeminiRouter` (key-fingerprint cooldown persistence), `SynthesisBudget`, `AiProviderSpi`, `OpenAiCompatProviders` (opt-in LAN), `ScriptGenerator`, `GeminiTtsClient`, `DjMemoryEngine`, `TtsPronunciationDictionary`, `CallerSeriesTracker`. |
| `audio/` | Pure-Kotlin in-place `BiquadFilter`, `DynamicsProcessor`, `BroadcastDspChain`, `BroadcastDspV2`, `MusicalBedSynth`, `ShiftSignatureSynth`, `ProgramMeter` (4× true peak + gated LUFS), `WavCodec`, `AndroidAudioPlayer`. |
| `music/` | `SwitchableMusicSource` + `MetadataPrivacyGate`, `SpotifyAuthManager` (PKCE S256), `SpotifyApiClient`, `DemoMusicSource` (60s offline), `LocalFolderMusicSource` (SAF), `MediaSessionTrackSensor`, `IcyStreamMusicSource`. |
| `telemetry/` | `TelemetryCollector`, `DeliveryMetrics`, `EwmaModelScoreboard`, `StructuredJsonlLogger`, `ReadinessEvaluator`, `StationDoctor`, `ShiftAndWeeklyDigest`, `IssueDiagnosticsBuilder`, opt-in `LanMetricsServer` & `OutboundHealthWebhook`. |
| `remote/` | Opt-in `CouchRemoteServer` (pairing tokens, rate/size limits, `SimpleQrMatrix`) & `VoiceCallInProcessor` (5–10s consent-gated call-in). |
| `features/` | `HallOfFameManager`, `StationPackManager`, `CustomAudioImporter`, opt-in `CaveFmAutomationReceiver`, `CaveFmTileService`, `CaveFmWidgetProvider`. |
| `ui/` | 5-tab console (`On Air`, `Playlists`, `Studio`, `Logs`, `System`), 3 AMOLED Kiosk skins, `OnboardingWizard`, feature ViewModels (`StationViewModel`, `PlaylistsViewModel`, `StudioViewModel`, `SystemViewModel`). |

## Architectural Invariants

1. **<300 LOC File Cap:** Every Kotlin file in `app/src/` stays strictly under 300 lines (enforced by `scripts/verify_all.sh` and CI).
2. **Single Lifecycle Owner:** `CaveFmService` owns station start/stop, wake lock, noisy/focus guards, and hourly DB/cache maintenance.
3. **Zero Network I/O Under Locks:** Commands and state transitions take short locks; HTTP, TTS, and disk I/O run outside locks and are fenced by `breakId` / `session` tokens.
4. **Opt-In Security Defaults:** LAN Prometheus (`:10880`), Couch Remote (`:10881`), Outbound Webhook, Local LAN AI, Automation intents, NotificationListener, and Demo Mode are all strictly **OFF by default** and require explicit user opt-in.
5. **Zero Secrets in Plain Storage:** All tokens and API keys live in AES-256-GCM `SecureStorage` and are registered in `SecretRedactor`.
