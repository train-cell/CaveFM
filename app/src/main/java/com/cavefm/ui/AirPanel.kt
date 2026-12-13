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

fun StationUiState.canTrigger() = !outputLost && !muted && phase in setOf(DirectorPhase.MONITORING, DirectorPhase.ARMED)
