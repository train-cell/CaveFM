package com.cavefm.domain.model

import kotlinx.serialization.Serializable

enum class LanguageMode { EL, EN, BILINGUAL }

enum class AudioDuckMode { NATIVE_AUDIO_FOCUS_DUCK, CONCURRENT_DIRECT, PAUSE_RESUME_WITH_BED }

enum class FxPreset {
    FM_BROADCAST,
    PIRATE_GRITTY,
    LATE_NIGHT_INTIMATE,
    CLEAN_STUDIO,
    STINGER_CAVE_FX,
    TELEPHONE_CALLER,
}

/** Deterministic format-clock knobs; every value is editable in Settings. */
@Serializable
data class FormatClockConfig(
    val pollIntervalSec: Int = 4,
    val pregenTriggerRatio: Float = 0.65f,
    val minTrackDurationSec: Int = 75,
    val stingerEveryNTracks: Int = 2,
    val djBreakMinTracks: Int = 3,
    val djBreakMaxTracks: Int = 4,
    val skitEveryNTracks: Int = 9,
    val multiSpeakerEveryNBreaks: Int = 4,
    val newsBulletinIntervalMin: Int = 120,
    val maxScriptWords: Int = 65,
    val maxMultiSpeakerWords: Int = 95,
    val minScriptWords: Int = 24,
    val antiRepetitionHistory: Int = 10,
)

@Serializable
data class AudioSettings(
    val duckMode: AudioDuckMode = AudioDuckMode.NATIVE_AUDIO_FOCUS_DUCK,
    val defaultFxPreset: FxPreset = FxPreset.FM_BROADCAST,
    val prependStaticSfx: Boolean = true,
    val voiceGainDb: Float = 0f,
    val bedDuckDb: Float = -18f,
    val cacheMaxFiles: Int = 30,
    val cacheMaxAgeHours: Int = 12,
)

/**
 * Immutable station configuration. Contains zero secrets — safe to export to
 * JSON for community sharing and diagnostics.
 */
@Serializable
data class StationSettings(
    val stationName: String = "Cave FM",
    val frequency: String = "108.8 Underground",
    val language: LanguageMode = LanguageMode.BILINGUAL,
    val timezone: String = "Europe/Athens",
    val edginess: Int = 8,
    val customSystemPrompt: String = "",
    val city: String = "Athens",
    val lat: Double = 37.9838,
    val lon: Double = 23.7275,
    val rssFeeds: List<String> =
        listOf(
            "https://www.in.gr/feed/",
            "https://www.tanea.gr/feed/",
        ),
    val formatClock: FormatClockConfig = FormatClockConfig(),
    val llmModels: List<String> =
        listOf(
            "gemini-2.5-flash",
            "gemini-2.5-flash-lite",
            "gemini-3.5-flash-lite",
            "gemini-3.1-flash-lite",
            "gemma-4-31b-it",
            "gemini-3.8-flash",
            "gemini-3.6-flash",
            "gemini-4-hydrogen",
        ),
    val ttsModels: List<String> =
        listOf(
            "gemini-3.8-flash-tts",
            "gemini-3.8-flash-lite-tts",
            "gemini-3.1-flash-tts-preview",
            "gemini-2.5-flash-preview-tts",
        ),
    val audio: AudioSettings = AudioSettings(),
    val batteryTempWarnC: Float = 42.0f,
    val diskFreeWarnMb: Int = 500,
    val oledBurnInProtection: Boolean = true,
    val autoStartOnBoot: Boolean = false,
) {
    init {
        require(edginess in 1..10) { "edginess must be 1..10" }
        require(formatClock.pregenTriggerRatio in 0.05f..0.95f) { "pregen ratio out of range" }
    }
}
