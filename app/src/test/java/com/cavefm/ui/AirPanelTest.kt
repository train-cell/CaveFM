package com.cavefm.ui

import com.cavefm.domain.model.DirectorPhase
import com.cavefm.domain.model.TrackInfo
import com.cavefm.ui.viewmodel.StationUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AirPanelTest {
    private val track = TrackInfo("x", "title", "artist", durationMs = 120000, isPlaying = true)

    @Test fun neverInventTimeOrReadiness() {
        val s = StationUiState(phase = DirectorPhase.ARMED, currentTrack = track)
        assertEquals(42L, s.remaining(78000))
        assertNull(s.copy(currentTrack = null).remaining(0))
        assertNull(s.copy(currentTrack = track.copy(isPlaying = false)).remaining(12000))
        assertNull(s.copy(outputLost = true).remaining(78000))
        assertNull(s.copy(muted = true).remaining(78000))
        assertNull(s.remaining(123000))
    }

    @Test fun routeLossBeatsEverything() {
        val s = StationUiState(phase = DirectorPhase.ON_AIR, outputLost = true, muted = true)
        assertEquals(AirMode.SUSPENDED, s.mode())
        assertFalse(s.canTrigger())
        assertFalse(StationUiState().canTrigger())
        assertTrue(StationUiState(phase = DirectorPhase.MONITORING).canTrigger())
    }
}
