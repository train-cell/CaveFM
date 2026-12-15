package com.cavefm.testutil

import com.cavefm.audio.dsp.WavCodec
import com.cavefm.audio.playback.AudioPlayer
import com.cavefm.audio.playback.PlaybackResult
import com.cavefm.brain.AvoidEntry
import com.cavefm.brain.BroadcastContext
import com.cavefm.data.db.BroadcastLogDao
import com.cavefm.data.db.BroadcastLogEntity
import com.cavefm.domain.model.SegmentType
import com.cavefm.domain.model.ShoutoutItem
import com.cavefm.domain.model.TrackInfo
import com.cavefm.radio.BreakArtifact
import com.cavefm.radio.BreakFactory
import com.cavefm.radio.BreakRequest
import com.cavefm.radio.ContextProvider
import com.cavefm.radio.FallbackSource
import com.cavefm.radio.MusicSource
import com.cavefm.radio.ShoutoutSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

/** Shared recording test doubles for RadioDirector and StationViewModel suites. */
class FakeMusicSource : MusicSource {
    var track: TrackInfo? = null
    var queued: TrackInfo? = null
    val contextsPlayed = mutableListOf<String?>()

    override suspend fun state() = track

    override suspend fun nextInQueue() = queued

    override suspend fun playContext(uri: String?): Boolean {
        contextsPlayed.add(uri)
        return true
    }
}

class FakeContextProvider : ContextProvider {
    var headline: String? = null
    var lastNextTrack: String? = null

    override suspend fun snapshot(
        segment: SegmentType,
        shiftId: String,
        djName: String,
        prevTrack: String?,
        nextTrack: String?,
        shoutout: String?,
        avoidHistory: List<AvoidEntry>,
    ): BroadcastContext {
        lastNextTrack = nextTrack
        return BroadcastContext(segment, shiftId, djName, "02:00", "11C", prevTrack, nextTrack, headline, shoutout)
    }

    override suspend fun freshHeadline() = headline

    override suspend fun markHeadlineUsed(title: String) {
        if (headline == title) headline = null
    }
}

class FakeBreakFactory : BreakFactory {
    var produceCount = 0
    var failWith: Exception? = null

    override suspend fun produce(request: BreakRequest): BreakArtifact {
        produceCount++
        failWith?.let { throw it }
        return BreakArtifact(
            filePath = tempWavFile(),
            transcript = "DJ line ${request.segment}",
            segmentType = request.segment,
            personaName = request.persona.name,
            durationSec = 3f,
            llmModel = "m",
            llmKeyId = "k",
            ttsModel = "t",
            ttsKeyId = "k",
            llmMs = 1,
            ttsMs = 1,
            dspMs = 1,
            avoidSummary = "02:00 | \"DJ line\" | topic:${request.segment.name.lowercase()}",
        )
    }
}

class FakeFallbackSource : FallbackSource {
    override suspend fun random() =
        BreakArtifact(
            filePath = tempWavFile(),
            transcript = "offline",
            segmentType = SegmentType.OFFLINE_FALLBACK,
            personaName = "Cave FM",
            durationSec = 2f,
            llmModel = "offline",
            llmKeyId = "offline",
            ttsModel = "offline",
            ttsKeyId = "offline",
            llmMs = 0,
            ttsMs = 0,
            dspMs = 0,
        )
}

class FakeShoutoutSource : ShoutoutSource {
    val pending = mutableListOf<ShoutoutItem>()
    val consumed = mutableListOf<Long>()
    val inserted = mutableListOf<ShoutoutItem>()
    val undone = mutableListOf<Long>()
    private var nextId = 1L

    override suspend fun pending() = pending.toList()

    override suspend fun insert(item: ShoutoutItem): Long {
        inserted.add(item)
        val id = nextId++
        pending.add(item.copy(id = id))
        return id
    }

    override suspend fun undo(id: Long) {
        undone.add(id)
        pending.removeAll { it.id == id }
    }

    override suspend fun consume(id: Long) {
        consumed.add(id)
    }
}

class FakeBroadcastLogDao : BroadcastLogDao {
    val inserted = mutableListOf<BroadcastLogEntity>()

    override suspend fun insert(entry: BroadcastLogEntity): Long {
        inserted.add(entry)
        return inserted.size.toLong()
    }

    override fun recent(limit: Int): Flow<List<BroadcastLogEntity>> = MutableStateFlow(inserted.takeLast(limit))

    override suspend fun pruneOlderThan(cutoffEpochMs: Long): Int = 0

    override suspend fun count(): Int = inserted.size
}

class FakeAudioPlayer : AudioPlayer {
    val plays = mutableListOf<Pair<Int, Int>>()

    override suspend fun play(
        pcm: FloatArray,
        sampleRate: Int,
        requiresPause: Boolean,
    ): PlaybackResult {
        plays.add(pcm.size to sampleRate)
        return PlaybackResult(pcm.size / sampleRate.toFloat(), 0.5f, true)
    }

    override val rmsLevel = MutableSharedFlow<Float>()
}

fun tempWavFile(): String {
    val f = File.createTempFile("break", ".wav")
    f.deleteOnExit()
    f.writeBytes(WavCodec.encode(shortArrayOf(0, 1000, -1000), 24000))
    return f.path
}
