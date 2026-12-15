# ADR 0003 — Pluggable Music Sources & Metadata Privacy Boundary

- **Status:** Accepted
- **Context:** Hard-coding Spotify REST polling prevents offline/airplane-mode usage, blocks users of local MP3/FLAC libraries or other players, and leaks track titles into external AI prompts even when a user wants local privacy.
- **Decision:** `MusicSource` exposes explicit `SourceCapabilities` (`canBrowsePlaylists`, `canControlPlayback`, `canQueue`, `allowsAiMetadata`). `SwitchableMusicSource` fences source changes with a monotonic generation counter to drop late in-flight polls. `MetadataPrivacyGate` strips track titles and artists before AI prompts whenever `allowsAiMetadata` is false.
- **Consequences:** Clean support for Spotify PKCE, 60s Offline Demo, Local SAF folders, opt-in MediaSession sensing, and ICY streams while guaranteeing zero metadata leakage.
