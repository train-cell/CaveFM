# ADR 0002 — Break Delivery Fencing & Transactional Commits

- **Status:** Accepted
- **Context:** Slow LLM/TTS rendering, user skips, mute, output loss, or track repeats can overlap with prior breaks. Early versions could arm stale breaks or consume shoutouts when playback failed or files were deleted.
- **Decision:** `BreakDelivery` assigns each attempt a unique `breakId` and separates render and playback into independent cancellable jobs. Every completion checks `activeId == breakId` under a short lock. `BroadcastLogDao.insert`, `shoutouts.consume`, and `markHeadlineUsed` commit together inside a single Room transaction ONLY after confirmed playback success (`PlaybackResult.success && durationSec > 0`).
- **Consequences:** Zero double-airing, zero lost shoutouts on failure or fallback, and recoverable unknown status if the process crashes mid-break.
