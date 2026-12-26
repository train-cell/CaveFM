package com.cavefm.testutil

import com.cavefm.core.KeyValueStore
import com.cavefm.domain.model.ArmedBreak
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.FxPreset
import com.cavefm.domain.model.SegmentType
import com.cavefm.domain.model.StationSettings
import com.cavefm.domain.model.TrackInfo

/** In-memory KeyValueStore for JVM security tests. */
class FakeKeyValueStore : KeyValueStore {
    val map = mutableMapOf<String, String>()

    override fun getString(key: String): String? = map[key]

    override fun putString(
        key: String,
        value: String,
    ) {
        map[key] = value
    }

    override fun remove(key: String) {
        map.remove(key)
    }
}

object TestFixtures {
    val geminiKey = "AIzaSyTest-1234567890abcdefghij"
    val spotifyToken = "spotify_access_abc123"
    val spotifyRefresh = "spotify_refresh_xyz789"

    fun persona(
        name: String = "Static",
        start: Int = 7,
        end: Int = 15,
    ) = DjPersona(
        id = 1,
        name = name,
        subtitle = "Test",
        startHour = start,
        endHour = end,
        voiceName = "Charon",
        fxPreset = FxPreset.FM_BROADCAST,
        isDefault = true,
    )

    fun settings() = StationSettings()

    fun track(
        id: String = "t1",
        name: String = "Nightcall",
        artist: String = "Kavinsky",
        durationMs: Long = 240_000,
        progressMs: Long = 0,
        isPlaying: Boolean = true,
    ) = TrackInfo(
        id = id,
        name = name,
        artist = artist,
        durationMs = durationMs,
        progressMs = progressMs,
        isPlaying = isPlaying,
    )

    fun armed(
        trackId: String = "t1",
        segment: SegmentType = SegmentType.TRACK_BRIDGE,
        transcript: String = "Test break",
        persona: String = "Echo",
    ) = ArmedBreak(
        armedForTrackId = trackId,
        segmentType = segment,
        filePath = "",
        transcript = transcript,
        personaName = persona,
        llmModel = "",
        ttsModel = "",
        ttsKeyId = "",
        llmKeyId = "",
        llmMs = 0,
        ttsMs = 0,
        dspMs = 0,
        durationSec = 6f,
    )
}
