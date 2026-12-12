package com.cavefm.music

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
            isPlaying = true,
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

/** Internet radio stream [MusicSource] with ICY metadata extraction and reconnect support. */
class IcyStreamMusicSource(
    private val http: OkHttpClient,
    private val streamUrlProvider: () -> String,
    private val allowsAiMetadata: () -> Boolean = { true },
) : MusicSource {
    private val current = MutableStateFlow<TrackInfo?>(null)

    @Volatile private var activeCall: okhttp3.Call? = null

    override val type: MusicSourceType = MusicSourceType.ICY_STREAM
    override val capabilities: SourceCapabilities
        get() =
            SourceCapabilities(
                canBrowsePlaylists = false,
                canControlPlayback = false,
                canQueue = false,
                allowsAiMetadata = allowsAiMetadata(),
            )

    fun pollMetadataOnce(): TrackInfo? {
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
        return runCatching {
            call.execute().use { resp ->
                val metaInt = resp.header("icy-metaint")?.toIntOrNull() ?: 0
                val body = resp.body?.byteStream() ?: return@use current.value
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
                        if (title.isNotBlank()) captured = IcyStreamParser.toTrackInfo(title, url)
                    }
                }
                if (call === activeCall) current.value = captured ?: current.value ?: IcyStreamParser.toTrackInfo("Web Radio", url)
                current.value
            }
        }.getOrNull()
    }

    override suspend fun state(): TrackInfo? = current.value

    override suspend fun nextInQueue(): TrackInfo? = null

    override suspend fun playContext(uri: String?): Boolean = false

    override fun close() {
        runCatching { activeCall?.cancel() }
        activeCall = null
        current.value = null
    }
}
