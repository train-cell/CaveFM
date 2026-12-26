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

    /** FIX-02: most restrictive of station setting and active music source capability. */
    fun effectiveAllows(
        settingsAllows: Boolean,
        capabilities: SourceCapabilities,
    ): Boolean = settingsAllows && capabilities.allowsAiMetadata

    /**
     * FIX-02: the shoutout text that reaches LLM/TTS. With metadata sharing off,
     * automatic dedications use a neutral message — no title, artist, sender or
     * history may leak. Explicit listener text stays separate from automatic fields.
     */
    fun shoutoutForAi(
        sender: String?,
        message: String?,
        allows: Boolean,
        isAutoDedication: Boolean = false,
        allowAiProvider: Boolean = true,
    ): String? {
        if (!allowAiProvider) return null
        if (sender.isNullOrBlank() && message.isNullOrBlank()) return null
        val isAuto =
            isAutoDedication ||
                (message?.startsWith("Next up by request:") == true) ||
                (sender == "Listener Dedication" && message.isNullOrBlank())
        if (isAuto) {
            if (!allows) return NEUTRAL_DEDICATION
            val body = message?.takeIf { it.isNotBlank() } ?: return NEUTRAL_DEDICATION
            return listOfNotNull(sender?.takeIf { it.isNotBlank() }, body).joinToString(": ")
        }
        if (message.isNullOrBlank()) return null
        return listOfNotNull(sender?.takeIf { it.isNotBlank() }, message).joinToString(": ")
    }

    fun shoutoutForAi(
        item: com.cavefm.domain.model.ShoutoutItem?,
        allows: Boolean,
    ): String? {
        if (item == null) return null
        val isAuto = item.isAutoDedication || item.message.startsWith("Next up by request:")
        return shoutoutForAi(
            sender = item.sender,
            message = item.message,
            allows = allows,
            isAutoDedication = isAuto,
            allowAiProvider = item.allowAiProvider,
        )
    }

    /**
     * FIX-02: Scrubs EVERY derived field at the provider boundary whenever
     * metadata sharing is off (prev/next track, recent transcripts, motifs,
     * behavior hints, notes, and automatic dedication titles).
     */
    fun sanitizeContext(
        ctx: com.cavefm.brain.BroadcastContext,
        allows: Boolean,
        shoutout: com.cavefm.domain.model.ShoutoutItem? = null,
    ): com.cavefm.brain.BroadcastContext {
        val safeShoutout =
            if (shoutout != null) {
                shoutoutForAi(shoutout, allows)
            } else if (!allows && ctx.shoutout?.contains("Next up by request:") == true) {
                NEUTRAL_DEDICATION
            } else {
                ctx.shoutout
            }
        if (allows) return ctx.copy(shoutout = safeShoutout)
        return ctx.copy(
            prevTrack = null,
            nextTrack = null,
            shoutout = safeShoutout,
            avoidHistory = emptyList(),
            avoidMotifs = emptyList(),
            behaviorHint = null,
            handoverNote = null,
        )
    }

    const val NEUTRAL_DEDICATION = "A listener dedication is queued for the next track."
}
