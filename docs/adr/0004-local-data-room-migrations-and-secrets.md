# ADR 0004 — Room Schema Migrations, Persistence & Encrypted Secrets

- **Status:** Accepted
- **Context:** Setting `exportSchema = false` risks data loss when adding telemetry, bookmarks, or queue columns. Key-index-based cooldowns also break when users add, delete, or reorder API keys.
- **Decision:** Enable `exportSchema = true` with checked-in `app/schemas/*.json` and explicit non-destructive migrations (`UPGRADE_1_2`) verified against real exported v1 schemas. Persist router cooldowns under SHA-256 `KeyFingerprint` prefixes (order-independent, zero raw secret) and keep every secret exclusively in Android Keystore AES-256-GCM `SecureStorage`.
- **Consequences:** Existing user history and bookmarks survive upgrades intact; exported settings JSON and community packs contain zero credentials or personal coordinates.
