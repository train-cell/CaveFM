package com.cavefm.music

import com.cavefm.core.SystemTimeProvider
import com.cavefm.core.TimeProvider
import com.cavefm.domain.model.TrackInfo
import com.cavefm.radio.MusicSource
import com.cavefm.radio.MusicSourceType
import com.cavefm.radio.SourceCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.InputStream

/** Pure ICY metadata stream parser (`StreamTitle='Artist - Title';`) for web radio streams. */
object IcyStreamParser {
    private val titleRegex = Regex("StreamTitle='([^']*)'")

    fun parseStream(
        input: InputStream,
        metaInt: Int,
        onTitle: (String) -> Unit,
    ) {
        if (metaInt <= 0) return
        val audioBuf = ByteArray(metaInt)
        while (true) {
            if (!readFully(input, audioBuf, metaInt)) break
            val lenByte = input.read()
            if (lenByte < 0) break
            val metaLen = lenByte * 16
            if (metaLen > 0) {
                val metaBuf = ByteArray(metaLen)
                if (!readFully(input, metaBuf, metaLen)) break
                val text = String(metaBuf, Charsets.UTF_8).trimEnd('\u0000')
                val title =
                    titleRegex
                        .find(text)
                        ?.groupValues
                        ?.getOrNull(1)
                        ?.trim()
                        .orEmpty()
                if (title.isNotBlank()) onTitle(title)
            }
        }
    }

    fun toTrackInfo(
        streamTitle: String,
        streamUrl: String,
        isPlaying: Boolean = true,
    ): TrackInfo {
        val parts = streamTitle.split(" - ", limit = 2)
        val artist = if (parts.size == 2) parts[0].trim() else "Web Stream"
        val title = if (parts.size == 2) parts[1].trim() else streamTitle.trim()
        return TrackInfo(
            id = "icy_${streamTitle.hashCode()}",
            name = title.ifBlank { "Live Stream" },
            artist = artist.ifBlank { "Web Stream" },
            durationMs = 0L,
            progressMs = 0L,
            isPlaying = isPlaying,
            contextUri = streamUrl,
        )
    }

    private fun readFully(
        input: InputStream,
        buf: ByteArray,
        length: Int,
    ): Boolean {
        var offset = 0
        while (offset < length) {
            val n = input.read(buf, offset, length - offset)
            if (n < 0) return false
            offset += n
        }
        return true
    }
}

/**
 * Internet radio stream [MusicSource] with ICY metadata extraction, real player
 * playback confirmation, staleness expiration (FIX-16), and offlineStrict gate (NEW-16).
 */
class IcyStreamMusicSource(
    private val http: OkHttpClient,
    private val streamUrlProvider: () -> String,
    private val allowsAiMetadata: () -> Boolean = { true },
    private val clock: TimeProvider = SystemTimeProvider(),
    private val offlineStrict: () -> Boolean = { false },
    private val metadataMaxAgeMs: Long = DEFAULT_METADATA_MAX_AGE_MS,
) : MusicSource {
    private val current = MutableStateFlow<TrackInfo?>(null)

    @Volatile private var activeCall: okhttp3.Call? = null

    @Volatile private var lastMetaMs: Long? = null

    @Volatile private var playerPlaying: Boolean = false

    @Volatile private var playerBuffering: Boolean = false

    @Volatile private var playerError: Boolean = false

    @Volatile private var playerAttached: Boolean = false

    override val type: MusicSourceType = MusicSourceType.ICY_STREAM
    override val capabilities: SourceCapabilities
        get() =
            SourceCapabilities(
                canBrowsePlaylists = false,
                canControlPlayback = false,
                canQueue = false,
                allowsAiMetadata = allowsAiMetadata(),
                hasKnownDuration = false,
            )

    /** FIX-16: Real audio playback confirmation comes from MediaPlayer, not from metadata receipt. */
    fun reportPlayerState(
        playing: Boolean,
        buffering: Boolean = false,
        error: Boolean = false,
    ) {
        playerAttached = true
        playerPlaying = playing
        playerBuffering = buffering
        playerError = error
        if (error) {
            current.value = null
            lastMetaMs = null
        } else {
            val url = streamUrlProvider().trim()
            val prev = current.value
            if (playing && prev == null && url.startsWith("https://")) {
                current.value = IcyStreamParser.toTrackInfo("Live Stream", url, isPlaying = !buffering)
            } else if (prev != null) {
                current.value = prev.copy(isPlaying = playing && !buffering)
            }
        }
    }

    fun pollMetadataOnce(): TrackInfo? {
        if (offlineStrict()) {
            close()
            return null
        }
        val url = streamUrlProvider().trim()
        if (url.isBlank() || !url.startsWith("https://")) return null
        val req =
            Request
                .Builder()
                .url(url)
                .header("Icy-MetaData", "1")
                .get()
                .build()
        val call = http.newCall(req)
        activeCall = call
        val result =
            runCatching {
                call.execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                    val metaInt = resp.header("icy-metaint")?.toIntOrNull() ?: 0
                    val body = resp.body?.byteStream() ?: return@use null
                    var captured: TrackInfo? = null
                    if (metaInt in 1..1048576) {
                        val buf = ByteArray(metaInt)
                        var read = 0
                        while (read < metaInt) {
                            val n = body.read(buf, read, metaInt - read)
                            if (n < 0) break
                            read += n
                        }
                        val lenByte = body.read()
                        if (lenByte > 0) {
                            val meta = ByteArray(lenByte * 16)
                            var m = 0
                            while (m < meta.size) {
                                val n = body.read(meta, m, meta.size - m)
                                if (n < 0) break
                                m += n
                            }
                            val title =
                                Regex("StreamTitle='([^']*)'")
                                    .find(String(meta, Charsets.UTF_8))
                                    ?.groupValues
                                    ?.getOrNull(1)
                                    ?.trim()
                                    .orEmpty()
                            if (title.isNotBlank()) {
                                val active = if (playerAttached) playerPlaying && !playerBuffering else true
                                captured = IcyStreamParser.toTrackInfo(title, url, isPlaying = active)
                                lastMetaMs = clock.epochMillis()
                            }
                        }
                    }
                    if (call === activeCall) {
                        val active = if (playerAttached) playerPlaying && !playerBuffering else true
                        current.value = captured ?: current.value?.copy(isPlaying = active)
                            ?: IcyStreamParser.toTrackInfo("Live Stream", url, isPlaying = active)
                    }
                    current.value
                }
            }
        if (result.isFailure && call === activeCall) {
            // FIX-16: On network drop, never keep asserting the stale title as playing.
            current.value = null
            lastMetaMs = null
        }
        return result.getOrNull()
    }

    override suspend fun state(): TrackInfo? {
        if (offlineStrict() || playerError) return null
        val cur = current.value ?: return null
        val age = metadataAgeMs(clock.epochMillis())
        val effectivePlaying = if (playerAttached) playerPlaying && !playerBuffering else cur.isPlaying
        return if (age != null && age > metadataMaxAgeMs) {
            cur.copy(name = "Live Stream", artist = "Web Stream", isPlaying = effectivePlaying)
        } else {
            cur.copy(isPlaying = effectivePlaying)
        }
    }

    override suspend fun nextInQueue(): TrackInfo? = null

    override suspend fun playContext(uri: String?): Boolean = false

    override fun close() {
        runCatching { activeCall?.cancel() }
        activeCall = null
        current.value = null
        lastMetaMs = null
        playerPlaying = false
        playerBuffering = false
        playerError = false
        playerAttached = false
    }

    /** FIX-16: metadata staleness in ms; null when never captured. */
    fun metadataAgeMs(nowMs: Long): Long? = lastMetaMs?.let { (nowMs - it).coerceAtLeast(0L) }

    companion object {
        const val DEFAULT_METADATA_MAX_AGE_MS = 10 * 60_000L
    }
}
