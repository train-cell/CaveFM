package com.cavefm.music

import com.cavefm.domain.model.TrackInfo
import com.cavefm.radio.MusicSource
import com.cavefm.radio.MusicSourceType
import com.cavefm.radio.SourceCapabilities
import java.util.concurrent.atomic.AtomicLong

/**
 * Generation-fenced [MusicSource] delegator: switching sources mid-poll drops any
 * late result from the retired source, closes its callbacks, and notifies listeners
 * so stale cues are cancelled cleanly.
 */
class SwitchableMusicSource(
    initial: MusicSource,
) : MusicSource {
    private val generation = AtomicLong(0L)

    @Volatile private var active: MusicSource = initial
    var onSourceChanged: ((MusicSourceType) -> Unit)? = null

    override val type: MusicSourceType get() = active.type
    override val capabilities: SourceCapabilities get() = active.capabilities

    fun switchTo(next: MusicSource) {
        val old = active
        if (old === next) return
        generation.incrementAndGet()
        active = next
        runCatching { old.close() }
        onSourceChanged?.invoke(next.type)
    }

    override suspend fun state(): TrackInfo? {
        val gen = generation.get()
        val src = active
        val result = src.state()
        return if (generation.get() == gen) result else null
    }

    override suspend fun nextInQueue(): TrackInfo? {
        val gen = generation.get()
        val src = active
        val result = src.nextInQueue()
        return if (generation.get() == gen) result else null
    }

    override suspend fun playContext(uri: String?): Boolean {
        val src = active
        if (!src.capabilities.canControlPlayback) return false
        val gen = generation.get()
        val ok = src.playContext(uri)
        return generation.get() == gen && ok
    }

    override fun close() {
        generation.incrementAndGet()
        runCatching { active.close() }
    }
}

/**
 * Enforces explicit metadata privacy boundaries: when a music source does not
 * permit sharing track metadata with external AI models, track titles and artists
 * are stripped before reaching prompts, TTS, logs, or exports.
 */
object MetadataPrivacyGate {
    fun forAi(
        track: TrackInfo?,
        capabilities: SourceCapabilities,
    ): TrackInfo? = if (capabilities.allowsAiMetadata) track else null

    /** Keeps symbolic track ID/timing for Director fencing while stripping title/artist when restricted. */
    fun forDirector(
        track: TrackInfo?,
        capabilities: SourceCapabilities,
    ): TrackInfo? {
        if (track == null || capabilities.allowsAiMetadata) return track
        return track.copy(name = "", artist = "", albumArtUrl = null)
    }

    fun describeForPrompt(
        track: TrackInfo?,
        capabilities: SourceCapabilities,
    ): String {
        val allowed = forAi(track, capabilities) ?: return ""
        return allowed.displayName
    }
}
