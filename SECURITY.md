# Security Policy — CaveFM

CaveFM is designed as a security-by-default, outbound-only native Android application for unattended 24/7 operation.

## Security Architecture

1. **Encrypted-at-Rest Credentials (`core/SecureStorage.kt`):**
   - All BYOK Google Gemini API keys, Spotify Client ID, and Spotify OAuth2 tokens are encrypted using **Android Keystore `AES-256-GCM`** (`cavefm_master_key`) with a fresh random 12-byte IV per encryption.
   - Secrets are never written to Room SQLite, exported station JSON configs, or diagnostics reports.
2. **Header-Only Gemini Authentication:**
   - Gemini API keys are sent exclusively via the `x-goog-api-key` HTTP header — never in URL query parameters (`?key=...`), preventing exposure in HTTP stack traces or proxy logs.
3. **Spotify OAuth2 PKCE (`music/SpotifyAuthManager.kt`):**
   - Implements RFC 7636 Authorization Code Flow with `S256` PKCE challenge and per-request CSRF `state` verification on the `cavefm://spotify-callback` redirect.
   - No Spotify Client Secret is ever embedded in the APK.
   - Concurrent token refresh is serialized behind a single-flight `Mutex`.
4. **Secret-Redacting Logging & Diagnostics (`core/RedactedLogger.kt`, `telemetry/DiagnosticsExporter.kt`):**
   - `SecretRedactor` scrubs all registered secrets plus `AIza[0-9A-Za-z_-]{20,}` and `Bearer ...` patterns across log messages, exception stack traces, JSON reports, and Prometheus metrics before output.
5. **Android Platform Hardening (`AndroidManifest.xml`):**
   - `android:allowBackup="false"` and `android:fullBackupContent="false"` prevent cloud backup extraction of local databases and encrypted vaults.
   - `android:usesCleartextTraffic="false"` enforces HTTPS across all outbound calls.
   - Zero inbound network listeners/ports are opened.
   - Zero external storage permissions are requested; all assets and cache remain strictly in app-private internal storage.

## Reporting a Vulnerability

If you discover a security issue (secret leakage, credential handling flaw, or manifest exposure):
- **Do not** open a public GitHub issue containing exploit details or live credentials.
- Report privately to the repository maintainers via GitHub Security Advisories with reproduction steps and affected file/line references.
- We will acknowledge receipt, add a regression test reproducing the issue, and publish a patch promptly.
