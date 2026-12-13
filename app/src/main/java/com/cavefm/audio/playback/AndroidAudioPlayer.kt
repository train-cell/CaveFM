package com.cavefm.audio.playback

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import com.cavefm.domain.model.AudioDuckMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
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
    private val duckMode: AudioDuckMode = AudioDuckMode.NATIVE_AUDIO_FOCUS_DUCK,
    private val duckSettleMs: Long = 180,
    private val sleeper: (Long) -> Unit = { Thread.sleep(it) },
) : AudioPlayer {
    private val _rmsLevel = MutableSharedFlow<Float>(extraBufferCapacity = 128)
    override val rmsLevel: Flow<Float> = _rmsLevel

    override suspend fun play(
        pcm: FloatArray,
        sampleRate: Int,
    ): PlaybackResult {
        if (pcm.isEmpty()) return PlaybackResult(0f, 0f, true)
        val shorts = toShorts(pcm)
        emitRms(shorts, sampleRate)
        return when (duckMode) {
            AudioDuckMode.NATIVE_AUDIO_FOCUS_DUCK -> playWithDuck(shorts, sampleRate)
            AudioDuckMode.CONCURRENT_DIRECT -> playDirect(shorts, sampleRate)
            AudioDuckMode.PAUSE_RESUME_WITH_BED -> playPauseResume(shorts, sampleRate)
        }
    }

    private fun playWithDuck(
        shorts: ShortArray,
        sampleRate: Int,
    ): PlaybackResult {
        val focused = focus.requestDuckFocus()
        if (focused) sleeper(duckSettleMs)
        val sink = sinkFactory.create(sampleRate, stereo = false)
        var peak = 0f
        try {
            peak = writeAndMeasure(sink, shorts)
            return PlaybackResult(shorts.size / sampleRate.toFloat(), peak, true)
        } catch (e: Exception) {
            return PlaybackResult(0f, peak, false, e.message)
        } finally {
            sink.release()
            focus.abandonFocus()
        }
    }

    private fun playDirect(
        shorts: ShortArray,
        sampleRate: Int,
    ): PlaybackResult {
        val sink = sinkFactory.create(sampleRate, stereo = false)
        return try {
            val peak = writeAndMeasure(sink, shorts)
            PlaybackResult(shorts.size / sampleRate.toFloat(), peak, true)
        } catch (e: Exception) {
            PlaybackResult(0f, 0f, false, e.message)
        } finally {
            sink.release()
        }
    }

    private suspend fun playPauseResume(
        shorts: ShortArray,
        sampleRate: Int,
    ): PlaybackResult {
        music?.let { runCatching { it.pause() } }
        val sink = sinkFactory.create(sampleRate, stereo = false)
        return try {
            val peak = writeAndMeasure(sink, shorts)
            PlaybackResult(shorts.size / sampleRate.toFloat(), peak, true)
        } catch (e: Exception) {
            PlaybackResult(0f, 0f, false, e.message)
        } finally {
            sink.release()
            music?.let { runCatching { it.resume() } }
        }
    }

    private fun writeAndMeasure(
        sink: PcmSink,
        shorts: ShortArray,
    ): Float {
        sink.write(shorts)
        var peak = 0f
        for (s in shorts) peak = maxOf(peak, abs(s.toInt()) / 32768f)
        return peak
    }

    private fun emitRms(
        shorts: ShortArray,
        sampleRate: Int,
    ) {
        val chunk = (sampleRate / 20).coerceAtLeast(1)
        var i = 0
        while (i < shorts.size) {
            val end = minOf(i + chunk, shorts.size)
            var sum = 0.0
            for (j in i until end) sum += (shorts[j] / 32768f).toDouble().let { it * it }
            val rms = sqrt(sum / (end - i)).toFloat()
            _rmsLevel.tryEmit(rms)
            i = end
        }
    }

    private fun toShorts(pcm: FloatArray): ShortArray = ShortArray(pcm.size) { (pcm[it].coerceIn(-1f, 1f) * 32767f).toInt().toShort() }

    companion object {
        fun fromContext(
            context: Context,
            duckMode: AudioDuckMode,
            music: MusicControl? = null,
        ): AndroidAudioPlayer {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            return AndroidAudioPlayer(
                focus = AndroidFocusController(am),
                sinkFactory = AndroidPcmSinkFactory(),
                music = music,
                duckMode = duckMode,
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
        track.play()
        track.write(samples, 0, samples.size)
        track.stop()
    }

    override fun release() {
        runCatching { track.release() }
    }
}
