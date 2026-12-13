package com.cavefm.audio.playback

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import com.cavefm.domain.model.AudioDuckMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.sqrt

/** AudioFocus seam: production wraps AudioManager, tests use a fake. */
interface FocusController {
    fun requestDuckFocus(): Boolean

    fun abandonFocus()
}

/** PCM sink seam: production wraps AudioTrack, tests use a fake. */
interface PcmSink {
    fun write(samples: ShortArray)

    fun stop() {}

    fun release()
}

interface PcmSinkFactory {
    fun create(
        sampleRate: Int,
        stereo: Boolean,
    ): PcmSink
}

/** Minimal Spotify control seam for PAUSE_RESUME_WITH_BED. */
interface MusicControl {
    suspend fun pause()

    suspend fun resume()
}

/**
 * Native Android playback with true FM talkover ducking. In every duck mode
 * the AudioTrack is released and focus abandoned inside a guaranteed
 * `finally`, so Spotify always swells back to 100% even on cancellation.
 */
class AndroidAudioPlayer(
    private val focus: FocusController,
    private val sinkFactory: PcmSinkFactory,
    private val music: MusicControl? = null,
    private val duckModeProvider: () -> AudioDuckMode = { AudioDuckMode.NATIVE_AUDIO_FOCUS_DUCK },
    private val duckSettleMs: Long = 180,
    private val sleeper: suspend (Long) -> Unit = { delay(it) },
) : AudioPlayer {
    constructor(
        focus: FocusController,
        sinkFactory: PcmSinkFactory,
        music: MusicControl? = null,
        duckMode: AudioDuckMode,
        duckSettleMs: Long = 180,
        sleeper: suspend (Long) -> Unit = { delay(it) },
    ) : this(focus, sinkFactory, music, { duckMode }, duckSettleMs, sleeper)

    private val _rmsLevel = MutableSharedFlow<Float>(extraBufferCapacity = 128)
    override val rmsLevel: Flow<Float> = _rmsLevel

    private val activeSink = AtomicReference<PcmSink?>(null)

    override fun stopActive() {
        activeSink.getAndSet(null)?.let { runCatching { it.stop() } }
    }

    override suspend fun play(
        pcm: FloatArray,
        sampleRate: Int,
        requiresPause: Boolean,
    ): PlaybackResult {
        if (pcm.isEmpty()) return PlaybackResult(0f, 0f, true)
        val shorts = toShorts(pcm)
        return when (duckModeProvider()) {
            AudioDuckMode.NATIVE_AUDIO_FOCUS_DUCK -> playWithDuck(shorts, sampleRate)
            AudioDuckMode.CONCURRENT_DIRECT ->
                if (requiresPause) playPauseResume(shorts, sampleRate) else playDirect(shorts, sampleRate)
            AudioDuckMode.PAUSE_RESUME_WITH_BED -> playPauseResume(shorts, sampleRate)
        }
    }

    private suspend fun playWithDuck(
        shorts: ShortArray,
        sampleRate: Int,
    ): PlaybackResult {
        val focused = focus.requestDuckFocus()
        var sink: PcmSink? = null
        var peak = 0f
        try {
            if (focused) sleeper(duckSettleMs)
            currentCoroutineContext().ensureActive()
            sink = sinkFactory.create(sampleRate, stereo = false)
            activeSink.set(sink)
            peak = streamChunks(sink, shorts, sampleRate)
            return PlaybackResult(shorts.size / sampleRate.toFloat(), peak, true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return PlaybackResult(0f, peak, false, e.message)
        } finally {
            activeSink.compareAndSet(sink, null)
            sink?.release()
            _rmsLevel.tryEmit(0f)
            focus.abandonFocus()
        }
    }

    private suspend fun playDirect(
        shorts: ShortArray,
        sampleRate: Int,
    ): PlaybackResult {
        val sink = sinkFactory.create(sampleRate, stereo = false)
        activeSink.set(sink)
        return try {
            val peak = streamChunks(sink, shorts, sampleRate)
            PlaybackResult(shorts.size / sampleRate.toFloat(), peak, true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PlaybackResult(0f, 0f, false, e.message)
        } finally {
            activeSink.compareAndSet(sink, null)
            sink.release()
            _rmsLevel.tryEmit(0f)
        }
    }

    private suspend fun playPauseResume(
        shorts: ShortArray,
        sampleRate: Int,
    ): PlaybackResult {
        music?.let { runCatching { it.pause() } }
        var sink: PcmSink? = null
        return try {
            currentCoroutineContext().ensureActive()
            sink = sinkFactory.create(sampleRate, stereo = false)
            activeSink.set(sink)
            val peak = streamChunks(sink, shorts, sampleRate)
            PlaybackResult(shorts.size / sampleRate.toFloat(), peak, true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PlaybackResult(0f, 0f, false, e.message)
        } finally {
            activeSink.compareAndSet(sink, null)
            sink?.release()
            _rmsLevel.tryEmit(0f)
            music?.let { runCatching { it.resume() } }
        }
    }

    private suspend fun streamChunks(
        sink: PcmSink,
        shorts: ShortArray,
        sampleRate: Int,
    ): Float {
        val chunkSize = (sampleRate / 20).coerceAtLeast(1)
        var peak = 0f
        var i = 0
        while (i < shorts.size) {
            currentCoroutineContext().ensureActive()
            val end = minOf(i + chunkSize, shorts.size)
            val slice = if (i == 0 && end == shorts.size) shorts else shorts.copyOfRange(i, end)
            var sum = 0.0
            for (s in slice) {
                val norm = s / 32768f
                peak = maxOf(peak, abs(norm))
                sum += norm.toDouble() * norm
            }
            _rmsLevel.tryEmit(sqrt(sum / slice.size).toFloat().coerceIn(0f, 1f))
            sink.write(slice)
            i = end
        }
        return peak
    }

    private fun toShorts(pcm: FloatArray): ShortArray = ShortArray(pcm.size) { (pcm[it].coerceIn(-1f, 1f) * 32767f).toInt().toShort() }

    companion object {
        fun fromContext(
            context: Context,
            duckModeProvider: () -> AudioDuckMode,
            music: MusicControl? = null,
        ): AndroidAudioPlayer {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            return AndroidAudioPlayer(
                focus = AndroidFocusController(am),
                sinkFactory = AndroidPcmSinkFactory(),
                music = music,
                duckModeProvider = duckModeProvider,
            )
        }
    }
}

/** Real AudioManager focus wrapper using AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK. */
class AndroidFocusController(
    private val audioManager: AudioManager,
) : FocusController {
    private var request: AudioFocusRequest? = null

    override fun requestDuckFocus(): Boolean {
        val attrs =
            AudioAttributes
                .Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        val req =
            AudioFocusRequest
                .Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attrs)
                .setWillPauseWhenDucked(false)
                .build()
        request = req
        return audioManager.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    override fun abandonFocus() {
        request?.let { audioManager.abandonAudioFocusRequest(it) }
        request = null
    }
}

/** Real AudioTrack PCM sink (MODE_STREAM, 16-bit). */
class AndroidPcmSinkFactory : PcmSinkFactory {
    override fun create(
        sampleRate: Int,
        stereo: Boolean,
    ): PcmSink = AndroidPcmSink(sampleRate, stereo)
}

class AndroidPcmSink(
    private val sampleRate: Int,
    private val stereo: Boolean,
) : PcmSink {
    private val channelMask =
        if (stereo) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO
    private val minBuffer =
        AudioTrack.getMinBufferSize(sampleRate, channelMask, AudioFormat.ENCODING_PCM_16BIT)
    private val track: AudioTrack =
        AudioTrack(
            AudioAttributes
                .Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
            AudioFormat
                .Builder()
                .setSampleRate(sampleRate)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(channelMask)
                .build(),
            (minBuffer * 4).coerceAtLeast(4096),
            AudioTrack.MODE_STREAM,
            0,
        )

    override fun write(samples: ShortArray) {
        if (track.playState != AudioTrack.PLAYSTATE_PLAYING) track.play()
        track.write(samples, 0, samples.size)
    }

    override fun stop() {
        runCatching {
            if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                track.pause()
                track.flush()
                track.stop()
            }
        }
    }

    override fun release() {
        stop()
        runCatching { track.release() }
    }
}
