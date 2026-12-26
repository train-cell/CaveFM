# Security Policy — CaveFM

CaveFM is designed as a **privacy-by-default, offline-capable** native Android application for personal in-home playback and unattended 24/7 home-lab operation.

## Security & Privacy Architecture

1. **Encrypted-at-Rest Credentials (`core/SecureStorage.kt`):**
   - All BYOK Google Gemini API keys, Local LAN AI tokens, Spotify Client ID, Spotify OAuth2 tokens, Prometheus Bearer tokens, Webhook tokens, and Couch Remote operator/guest tokens are encrypted using **Android Keystore `AES-256-GCM`** (`cavefm_master_key`) with a fresh random 12-byte IV per encryption.
   - Secrets are never written to Room SQLite, exported station presets/backups, or diagnostics reports.
2. **Header-Only Gemini Authentication:**
   - Gemini API keys are sent exclusively via the `x-goog-api-key` HTTP header — never in URL query parameters (`?key=...`), preventing exposure in HTTP stack traces or proxy logs.
3. **Spotify OAuth2 PKCE (`music/SpotifyAuthManager.kt`):**
   - Implements RFC 7636 Authorization Code Flow with `S256` PKCE challenge and per-request CSRF `state` verification on the `cavefm://spotify-callback` redirect.
   - No Spotify Client Secret is ever embedded in the APK.
   - Concurrent token refresh is serialized behind a single-flight `Mutex` and blocked when `offlineStrict` is enabled.
4. **Metadata Privacy Gate & Strict Offline Mode (`music/SwitchableMusicSource.kt`, `di/AppContainer.kt`):**
   - Fresh installations default `allowSourceMetadataToAi = false` so third-party track titles, artists, auto-dedications, listening patterns, and memory notes never leave the device unless explicitly opted in.
   - Revoking metadata sharing mid-flight cancels in-progress synthesis before any retry or TTS call.
   - Enabling **Strict Offline Mode** (`offlineStrict`) persists across restarts, immediately terminates active ICY streams and LAN bridges, and blocks all cloud/LAN AI, key verification, `AssetFactory`, Spotify OAuth/API, ICY, RSS, weather/geocoding, Coil album art fetches, webhooks, and LAN servers.
5. **Safe Preset Export & Partial Import (`data/repo/SettingsTransfer.kt`):**
   - **Shared Station Presets** use an explicit allowlist (`SharedStationPreset`) excluding all URLs/query strings, coordinates, city names, LAN endpoints, custom prompts, house lore, favorite sources, weekly shows, voice profiles, and privacy/bridge consents.
   - **Private Backups** strip `user:pass@`, `?query` parameters, URL fragments, and `content://` SAF URIs.
   - **Partial JSON Import** never silently overwrites local privacy consents, active music source, bridge opt-ins, or `offlineStrict`.
6. **Opt-In Local LAN Bridges (ALL OFF by Default):**
   - LAN Prometheus Metrics (`:10880`) and LAN Couch Remote (`:10881`) are **strictly disabled by default** — zero listening sockets are opened unless explicitly turned on by the user in **System → Tuning**.
   - When enabled, bridges require independent revocable tokens (`RemoteTokenStore`), enforce strict payload/rate limits, and isolate **Guest tokens** to text-only dedications (returning HTTP `403 Forbidden` on all operator commands and `/api/voice` uploads, with host moderation and separate AI consent in Studio).
   - Turning a bridge OFF or activating `offlineStrict` closes its socket immediately.
7. **Secret-Redacting Logging & Diagnostics (`core/RedactedLogger.kt`, `telemetry/DiagnosticsExporter.kt`, `radio/SymbolicIncidentReplayer.kt`):**
   - `SecretRedactor` scrubs all registered secrets plus `AIza[0-9A-Za-z_-]{20,}` and `Bearer ...` patterns across log messages, stack traces, JSON reports, decision timelines, and Prometheus metrics.
   - Decision timeline exports and `SymbolicIncidentReplayer` fixtures contain zero API keys, URLs, prompts, or listener text.
8. **Android Platform Hardening (`AndroidManifest.xml`):**
   - `android:allowBackup="false"` and `android:fullBackupContent="false"` prevent cloud backup extraction of local databases and encrypted vaults.
   - `android:usesCleartextTraffic="false"` enforces HTTPS across all external outbound calls.
   - Zero broad external storage permissions are requested; local audio uses scoped Android Storage Access Framework (`OpenDocumentTree`), and all cache/assets remain in app-private internal storage.

## Reporting a Vulnerability

If you discover a security or privacy issue (secret leakage, credential handling flaw, guest-token bypass, or manifest exposure):
- **Do not** open a public GitHub issue containing exploit details or live credentials.
- Report privately to the repository maintainers via **GitHub Security Advisories** with reproduction steps and affected file/line references.
- We will acknowledge receipt, add a regression test reproducing the issue, and publish a patch promptly.
