package com.cavefm.ui

import com.cavefm.domain.model.DirectorPhase
import com.cavefm.domain.model.SegmentType
import com.cavefm.ui.viewmodel.StationUiState

enum class AirMode { SUSPENDED, STANDBY, MUTED, LOCAL, MIC, MUSIC, WAITING }

fun StationUiState.mode() =
    when {
        outputLost -> AirMode.SUSPENDED
        phase == DirectorPhase.STOPPED -> AirMode.STANDBY
        muted -> AirMode.MUTED
        speaking?.segmentType == SegmentType.OFFLINE_FALLBACK -> AirMode.LOCAL
        phase == DirectorPhase.ON_AIR -> AirMode.MIC
        currentTrack?.isPlaying == true -> AirMode.MUSIC
        else -> AirMode.WAITING
    }

fun StationUiState.remaining(progress: Long): Long? {
    val track = currentTrack ?: return null
    if (!track.isPlaying || progress !in 0 until track.durationMs || mode() != AirMode.MUSIC) return null
    return (track.durationMs - progress + 999L) / 1000L
}

/** FIX-07: Reflects true Director eligibility — disabled in DEMO, Quiet, muted, outputLost, or STOPPED/ON_AIR. */
fun StationUiState.canTrigger(
    source: String = "SPOTIFY",
    quiet: Boolean = false,
): Boolean =
    !outputLost &&
        !muted &&
        !quiet &&
        source != "DEMO" &&
        phase in setOf(DirectorPhase.MONITORING, DirectorPhase.ARMED)
