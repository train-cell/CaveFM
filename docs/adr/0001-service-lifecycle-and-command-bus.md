# ADR 0001 — Single Service Lifecycle Owner & Command Bus

- **Status:** Accepted
- **Context:** Starting or stopping playback simultaneously from Activity UI, BootReceiver, Quick Settings Tile, Home Widget, or Notification actions can create duplicate poll loops or orphaned wake locks.
- **Decision:** `CaveFmService` is the sole owner of station lifecycle (`START`, `STOP`, `FORCE_BREAK`, `DROP_STINGER`, `PLAY_SKIT`, `TOGGLE_MUTE`, `SKIP`, `BROADCASTER`, `CONFIRM_OUTPUT`). All UI screens, tiles, widgets, and opt-in automation receivers dispatch `StationCommand` intents through `CaveFmService.dispatch()`.
- **Consequences:** Idempotent start/stop, single `AudioManager.ACTION_AUDIO_BECOMING_NOISY` registration, clean wake lock release, and hourly maintenance isolated from break playback.
