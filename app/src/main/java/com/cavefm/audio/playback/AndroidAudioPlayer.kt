package com.cavefm.audio.playback

import android.content.Context
import android.media.AudioManager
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

    /** Graceful end-of-stream drain (no flush!) so BT A2DP plays the final syllable. */
    fun drain() {}

    /** Immediate abort (pause + flush + stop) on STOP STATION / BT disconnect. */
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
    private val drainTailMs: Long = 350,
    private val sleeper: suspend (Long) -> Unit = { delay(it) },
) : AudioPlayer {
    constructor(
        focus: FocusController,
        sinkFactory: PcmSinkFactory,
        music: MusicControl? = null,
        duckMode: AudioDuckMode,
        duckSettleMs: Long = 180,
        sleeper: suspend (Long) -> Unit = { delay(it) },
    ) : this(focus, sinkFactory, music, { duckMode }, duckSettleMs, 350, sleeper)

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
            sink.drain()
            if (drainTailMs > 0) sleeper(drainTailMs)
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
            sink.drain()
            if (drainTailMs > 0) sleeper(drainTailMs)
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
            sink.drain()
            if (drainTailMs > 0) sleeper(drainTailMs)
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
