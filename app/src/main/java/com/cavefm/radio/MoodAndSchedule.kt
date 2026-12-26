package com.cavefm.radio

import com.cavefm.core.KeyValueStore
import com.cavefm.core.TimeProvider
import com.cavefm.domain.model.FxPreset
import com.cavefm.domain.model.StationSettings
import java.time.ZoneId

/** Five 1-tap atomic Station Mood Presets (`FEA-05`). */
enum class StationMoodPreset(
    val title: String,
    val edginess: Int,
    val minTracks: Int,
    val maxTracks: Int,
    val skitEveryN: Int,
    val fxPreset: FxPreset,
    val promptOverlay: String,
) {
    UNDERGROUND_PIRATE(
        "Underground Pirate",
        edginess = 8,
        minTracks = 3,
        maxTracks = 4,
        skitEveryN = 9,
        fxPreset = FxPreset.PIRATE_GRITTY,
        promptOverlay = "Classic underground pirate energy, razor-sharp observations, gritty timing.",
    ),
    SAVAGE_ROAST(
        "Savage Roast",
        edginess = 10,
        minTracks = 2,
        maxTracks = 3,
        skitEveryN = 6,
        fxPreset = FxPreset.PIRATE_GRITTY,
        promptOverlay = "Maximum biting deadpan roast energy, ruthless wit on modern absurdities.",
    ),
    DEEP_FOCUS(
        "Deep Focus",
        edginess = 4,
        minTracks = 7,
        maxTracks = 8,
        skitEveryN = 18,
        fxPreset = FxPreset.LATE_NIGHT_INTIMATE,
        promptOverlay = "Minimalist, calm, brief studio presence — stay out of the music's way.",
    ),
    PARTY_GUESTS(
        "Party / Guests Over",
        edginess = 8,
        minTracks = 3,
        maxTracks = 4,
        skitEveryN = 8,
        fxPreset = FxPreset.FM_BROADCAST,
        promptOverlay = "Upbeat living-room crowd energy, shoutout-friendly banter, sharp punchlines.",
    ),
    INSOMNIA_3AM(
        "3 AM Insomnia",
        edginess = 6,
        minTracks = 5,
        maxTracks = 7,
        skitEveryN = 14,
        fxPreset = FxPreset.LATE_NIGHT_INTIMATE,
        promptOverlay = "Husky 3 AM whisper, nocturnal existential humor, slow intimate pacing.",
    ),
}

/** Applies Mood presets atomically without ever clobbering `customSystemPrompt`, with Undo. */
class MoodMacroReducer {
    private var previousSnapshot: StationSettings? = null
    private var applied: StationMoodPreset? = null
    private val pending = kotlinx.coroutines.flow.MutableStateFlow(false)
    val canUndo: kotlinx.coroutines.flow.StateFlow<Boolean> = pending

    fun apply(
        current: StationSettings,
        preset: StationMoodPreset,
    ): StationSettings {
        if (current.activeMoodPreset == preset.name &&
            current.edginess == preset.edginess &&
            current.formatClock.djBreakMinTracks == preset.minTracks &&
            current.formatClock.djBreakMaxTracks == preset.maxTracks &&
            current.formatClock.skitEveryNTracks == preset.skitEveryN &&
            current.audio.defaultFxPreset == preset.fxPreset
        ) {
            return current
        }
        previousSnapshot = current
        applied = preset
        pending.value = true
        return current.copy(
            edginess = preset.edginess,
            activeMoodPreset = preset.name,
            formatClock =
                current.formatClock.copy(
                    djBreakMinTracks = preset.minTracks,
                    djBreakMaxTracks = preset.maxTracks,
                    skitEveryNTracks = preset.skitEveryN,
                ),
            audio = current.audio.copy(defaultFxPreset = preset.fxPreset),
        )
    }

    fun undo(current: StationSettings): StationSettings {
        val prev = previousSnapshot ?: return current
        val selected = applied ?: return current
        previousSnapshot = null
        applied = null
        pending.value = false
        if (current.activeMoodPreset != selected.name)return current
        val cfg = current.formatClock

        fun <T> restore(
            value: T,
            expected: T,
            original: T,
        ) = if (value == expected)original else value
        val unchangedRange = cfg.djBreakMinTracks == selected.minTracks && cfg.djBreakMaxTracks == selected.maxTracks
        return current.copy(
            activeMoodPreset = prev.activeMoodPreset,
            edginess = restore(current.edginess, selected.edginess, prev.edginess),
            formatClock =
                cfg.copy(
                    djBreakMinTracks = if (unchangedRange)prev.formatClock.djBreakMinTracks else cfg.djBreakMinTracks,
                    djBreakMaxTracks = if (unchangedRange)prev.formatClock.djBreakMaxTracks else cfg.djBreakMaxTracks,
                    skitEveryNTracks = restore(cfg.skitEveryNTracks, selected.skitEveryN, prev.formatClock.skitEveryNTracks),
                ),
            audio =
                current.audio.copy(
                    defaultFxPreset = restore(current.audio.defaultFxPreset, selected.fxPreset, prev.audio.defaultFxPreset),
                ),
        )
    }

    companion object {
        fun overlayFor(presetName: String): String =
            StationMoodPreset.entries
                .firstOrNull { it.name == presetName }
                ?.promptOverlay
                .orEmpty()
    }
}

/**
 * Controls Music-Only Sleep Timer (`15/30/60m`, `A06`), DST-safe Quiet Hours (`FEA-08`),
 * and once-per-day Morning Wake-Up Drop (`08:30`) without ever queuing stale cues.
 */
class BroadcastScheduleController(
    private val store: KeyValueStore,
    private val clock: TimeProvider,
    private val zoneId: ZoneId,
) {
    @Volatile private var musicOnlyUntilMs: Long = store.getString("quiet_until")?.toLongOrNull() ?: 0L

    @Volatile private var sleepUntil = store.getString("sleep_until")?.toLongOrNull() ?: 0L

    fun sleep(minutes: Int) {
        sleepUntil = if (minutes <= 0)0L else clock.epochMillis() + minutes.coerceAtMost(240) * 60000L
        store.putString("sleep_until", sleepUntil.toString())
    }

    fun sleepRemainingMs(): Long? = sleepUntil.takeIf { it > 0 }?.let { (it - clock.epochMillis()).coerceAtLeast(0) }

    fun startMusicOnly(minutes: Int) {
        musicOnlyUntilMs = clock.epochMillis() + minutes.coerceIn(1, 240) * 60_000L
        store.putString("quiet_until", musicOnlyUntilMs.toString())
    }

    // NEW-05: music-only counted in whole tracks, reactive so On Air updates immediately.
    private val musicOnlyTracksFlow = kotlinx.coroutines.flow.MutableStateFlow(0)
    val musicOnlyTracksState: kotlinx.coroutines.flow.StateFlow<Int> = musicOnlyTracksFlow

    @Volatile private var waitNextFullTrack = false

    fun startMusicOnlyTracks(
        count: Int,
        startFromNextFullTrack: Boolean = false,
    ) {
        waitNextFullTrack = startFromNextFullTrack
        musicOnlyTracksFlow.value = count.coerceIn(1, 5)
    }

    fun musicOnlyTracksRemaining(): Int = musicOnlyTracksFlow.value

    /** Returns true when a naturally finished full track consumed one music-only slot. */
    fun consumeTrackFinished(): Boolean {
        val cur = musicOnlyTracksFlow.value
        if (cur <= 0) return false
        if (waitNextFullTrack) {
            waitNextFullTrack = false
            return false
        }
        musicOnlyTracksFlow.value = cur - 1
        return true
    }

    fun cancelMusicOnlyTracks() {
        waitNextFullTrack = false
        musicOnlyTracksFlow.value = 0
    }

    fun cancelMusicOnly() {
        musicOnlyUntilMs = 0L
        store.putString("quiet_until", "0")
    }

    fun musicOnlyRemainingSec(): Long {
        val rem = (musicOnlyUntilMs - clock.epochMillis()) / 1000L
        return rem.coerceAtLeast(0L)
    }

    private fun zone(settings: StationSettings) = runCatching { ZoneId.of(settings.timezone) }.getOrDefault(zoneId)

    fun isQuietHours(settings: StationSettings): Boolean {
        if (!settings.quietHoursEnabled) return false
        val now = clock.now(zone(settings))
        val curMin = now.hour * 60 + now.minute
        val startMin = settings.quietStartHour * 60 + settings.quietStartMinute
        val endMin = settings.quietEndHour * 60 + settings.quietEndMinute
        return if (startMin == endMin) {
            false
        } else if (startMin < endMin) {
            curMin in startMin until endMin
        } else {
            curMin >= startMin || curMin < endMin
        }
    }

    fun isVoiceSuppressed(settings: StationSettings): Boolean =
        musicOnlyRemainingSec() > 0L || musicOnlyTracksFlow.value > 0 || isQuietHours(settings)

    fun shouldTriggerMorningWakeup(settings: StationSettings): Boolean {
        if (!settings.morningWakeupEnabled) return false
        val now = clock.now(zone(settings))
        val today = now.toLocalDate().toString()
        if (store.getString(KEY_LAST_WAKEUP_DAY) == today) return false
        val curMin = now.hour * 60 + now.minute
        val targetMin = settings.morningWakeupHour * 60 + settings.morningWakeupMinute
        return curMin in targetMin..(targetMin + 15)
    }

    fun markMorningWakeupFired(settings: StationSettings? = null) {
        val today = clock.now(settings?.let(::zone) ?: zoneId).toLocalDate().toString()
        store.putString(KEY_LAST_WAKEUP_DAY, today)
    }

    companion object {
        const val KEY_LAST_WAKEUP_DAY = "morning_wakeup_last_day"
    }
}
