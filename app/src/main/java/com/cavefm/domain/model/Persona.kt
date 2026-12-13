package com.cavefm.domain.model

import kotlinx.serialization.Serializable

/** A broadcast segment the Format Clock can schedule. */
enum class SegmentType {
    TRACK_BRIDGE,
    CALLER_BIT,
    NEWS_BULLETIN,
    LISTENER_SHOUTOUT,
    PARODY_SKIT,
    STINGER,
    TIME_WEATHER,
    SHIFT_HANDOVER,
    OFFLINE_FALLBACK,
}

/**
 * One on-air personality. Shift windows are half-open `[startHour, endHour)`
 * in the station timezone; night shifts wrap past midnight (23 -> 7).
 */
@Serializable
data class DjPersona(
    val id: Long = 0,
    val name: String,
    val subtitle: String = "",
    val startHour: Int = 7,
    val endHour: Int = 15,
    val voiceName: String = "Charon",
    val fallbackVoiceName: String? = null,
    val fxPreset: FxPreset = FxPreset.FM_BROADCAST,
    val directorsNote: String = "",
    val styleRules: String = "",
    val languageOverride: LanguageMode? = null,
    val assignedPlaylistUri: String? = null,
    val assignedPlaylistName: String? = null,
    val isDefault: Boolean = false,
    val enabled: Boolean = true,
) {
    fun isActiveAt(hourOfDay: Int): Boolean =
        if (startHour <= endHour) {
            hourOfDay in startHour until endHour
        } else {
            hourOfDay >= startHour || hourOfDay < endHour
        }

    fun effectiveLanguage(fallback: LanguageMode): LanguageMode = languageOverride ?: fallback
}

/** A pre-rendered studio script (stinger, parody skit, offline fallback). */
@Serializable
data class PrebuiltScript(
    val id: Long = 0,
    val segmentType: SegmentType,
    val title: String,
    val text: String,
    val personaName: String? = null,
    val twoSpeaker: Boolean = false,
    val callerVoiceName: String? = null,
    val fxPreset: FxPreset = FxPreset.FM_BROADCAST,
)

/** Secondary caller voices for 2-speaker phone-in bits. */
val CALLER_VOICES = listOf("Kore", "Fenrir", "Leda", "Zephyr")
