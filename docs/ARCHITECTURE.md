# CaveFM Architecture

CaveFM is a 100% self-contained Native Android APK (Kotlin + Jetpack Compose Material 3, API 26–35, JDK 17) engineered as an autonomous offline-first AI radio appliance and open-source reference project.

## Core Pipeline

```mermaid
flowchart LR
  SRC["MusicSource SPI\n(Spotify / Local SAF / MediaSession / ICY / Demo)"] --> GATE["MetadataPrivacyGate\n(OFF by default on fresh install)"]
  GATE --> DIR["RadioDirector\n+ DirectorReducer + PendingTransition"]
  DIR --> FC["FormatClock + WeeklyShows\n+ RadioColumns + Schedule"]
  DIR --> CTX["ContextEngine\n(Clock, Weather, XXE-safe RSS/Atom, DJ Memory)"]
  DIR --> DEL["BreakDelivery\n(breakId-fenced async render + playback)"]
  DEL --> AI["AiProviderRegistry\n(Opt-in LAN OpenAI-compat -> Gemini Router)"]
  AI --> DSP["BroadcastDspChain + BroadcastDspV2\n(In-place EQ/Comp/De-esser/Haas/Beds · <= -1.5 dBFS)"]
  DSP --> WAV["Atomic WAV Cache\n+ AssetManifest SHA-256"]
  WAV --> PLAY["AndroidAudioPlayer + Output Profiles\n+ LivePlaybackPriorityGate"]
  PLAY --> ROOM["Room SQLite WAL (v3)\n(v1->v2->v3 migrated, StationLedger, Decisions, History, Guests)"]
```

## Module Map (`app/src/main/java/com/cavefm/`)

| Package | Responsibility |
|---|---|
| `di/` | Manual DI sub-graphs (`StorageGraph`, `AiGraph`, `RadioGraph`, `AlertsWiring`, `EventPersistence`, `LanBridges`, `RemoteWiring`) composed by thin `AppContainer` (zero Hilt/KAPT). |
| `radio/` | `RadioDirector`, pure `DirectorReducer`, `PendingTransitionTracker`, `BreakDelivery` & `BreakCommitter` (`breakId`-fenced), `FormatClock`, `WeeklyShowScheduler`, `ColumnScheduler`, `ListenerFeedbackStore`, `ShoutoutStatusResolver`, `AssetFactory` + SHA-256 `AssetManifestStore`, `HourRehearsalSimulator`, `MoodMacroReducer`, `BroadcastScheduleController`, `SymbolicIncidentReplayer`. |
| `brain/` | `GeminiRouter` (key-fingerprint cooldown persistence), `SynthesisBudget`, `AiProviderSpi`, `OpenAiCompatProviders` (opt-in LAN), `ScriptGenerator`, `GeminiTtsClient`, `VoicePipeline`, `DjMemoryEngine`, `TtsPronunciationDictionary`, `CallerSeriesTracker`. |
| `audio/` | Pure-Kotlin in-place `BiquadFilter`, `DynamicsProcessor` (`<= -1.5 dBFS` ceiling), `BroadcastDspChain`, `BroadcastDspV2`, `MusicalBedSynth`, `ShiftSignatureSynth`, `ProgramMeter` (4× true peak + gated LUFS), `WavCodec`, `AndroidAudioPlayer`. |
| `music/` | `SwitchableMusicSource` + `MetadataPrivacyGate`, `StationTransport`, `SourceResolver`, `IcyFallbackController`, `SmartShuffle`, `SpotifyAuthManager` (PKCE S256), `SpotifyApiClient`, `DemoMusicSource` (60s offline), `LocalFolderMusicSource` (SAF + Play Next queue), `MediaSessionTrackSensor` (self-excluding `com.cavefm`), `IcyStreamMusicSource`. |
| `service/` | `CaveFmService` (single lifecycle owner, wake lock, BT noisy/focus guards, hourly maintenance) and `MediaSessionControl` (`LOCAL_FOLDER`-only lock-screen media controls + `VISIBILITY_PRIVATE` title hiding). |
| `telemetry/` | `TelemetryCollector`, `Percentiles` (unified nearest-rank `p95`), `DeliveryMetrics`, `EwmaModelScoreboard`, `StructuredJsonlLogger`, `SourceReadiness` (`ReadinessEvaluator`), `ProductionPreview`, `StationDoctor`, `ShiftAndWeeklyDigest`, `DiagnosticsExporter`, opt-in `LanMetricsServer` & `OutboundHealthWebhook`. |
| `remote/` | Opt-in `CouchRemoteServer` (independent Operator & Guest tokens via `RemoteTokenStore`, HTTP 403/409/503 semantics, `X-CaveFM-Request-Id` idempotency, `SimpleQrMatrix`, responsive EL/EN `RemotePad`) & `VoiceCallInProcessor` (5–10s consent-gated call-in). |
| `features/` | `HallOfFameManager`, `StationPackManager`, `CustomAudioImporter`, opt-in `CaveFmAutomationReceiver`, `CaveFmTileService`, `CaveFmWidgetProvider`. |
| `ui/` | 5-tab console (`On Air`, `Lists`, `Studio`, `Logs`, `System`), Listener/Producer toggle, Classic View, 4 AMOLED Kiosk skins (including Living Room distance skin + Private Screen), `OnboardingWizard` inside `CaveFmNavHost`, feature ViewModels (`StationViewModel`, `PlaylistsViewModel`, `StudioViewModel`, `SystemViewModel`). |

## Architectural Invariants

1. **<300 LOC File Cap:** Every Kotlin file under `app/src/` (main & test) stays strictly under 300 lines (enforced by `scripts/verify_all.sh` and CI).
2. **Single Lifecycle Owner:** `CaveFmService` owns station start/stop, wake lock, noisy/focus guards, `MediaSessionControl`, and hourly DB/cache maintenance.
3. **Zero Network I/O Under Locks:** Commands and state transitions take short locks; HTTP, TTS, and disk I/O run outside locks and are fenced by `breakId` / `session` tokens.
4. **Privacy-by-Default & Strict Offline Mode:** `allowSourceMetadataToAi` defaults to `false` on fresh installs; LAN Prometheus (`:10880`), Couch Remote (`:10881`), Outbound Webhook, Local LAN AI, Automation intents, NotificationListener, Listening History, and ICY Local Fallback are all strictly **OFF by default**; `offlineStrict` cuts off every network path immediately.
5. **Zero Secrets in Plain Storage:** All tokens and API keys live in AES-256-GCM `SecureStorage`, are registered in `SecretRedactor`, and are stripped from shared presets, private backups, decision timeline exports, and symbolic replays.
