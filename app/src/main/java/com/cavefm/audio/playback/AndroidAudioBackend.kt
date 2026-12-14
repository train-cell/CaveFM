package com.cavefm.audio.playback

import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack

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

/** Real AudioTrack PCM sink factory (MODE_STREAM, 16-bit). */
class AndroidPcmSinkFactory : PcmSinkFactory {
    override fun create(
        sampleRate: Int,
        stereo: Boolean,
    ): PcmSink = AndroidPcmSink(sampleRate, stereo)
}

/**
 * Real Android AudioTrack sink.
 *
 * CRITICAL Bluetooth A2DP invariant:
 * - Normal completion calls [drain] (appends trailing silence + calls `stop()`
 *   WITHOUT `pause()`/`flush()`, letting AudioFlinger & BT A2DP play out every
 *   buffered syllable before release).
 * - Explicit abort ([stop]) calls `pause()` + `flush()` + `stop()` immediately.
 */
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
            (minBuffer * 4).coerceAtLeast(8192),
            AudioTrack.MODE_STREAM,
            0,
        )

    @Volatile
    private var drained = false

    override fun write(samples: ShortArray) {
        if (track.playState != AudioTrack.PLAYSTATE_PLAYING) track.play()
        track.write(samples, 0, samples.size)
    }

    override fun drain() {
        runCatching {
            if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                val channels = if (stereo) 2 else 1
                // Write 450 ms of trailing silence so BT A2DP codecs flush the final syllable.
                val tail = ShortArray((sampleRate * channels * 450) / 1000)
                track.write(tail, 0, tail.size)
                // MODE_STREAM stop() plays out remaining written frames (unlike pause+flush!).
                track.stop()
                drained = true
            }
        }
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
        if (!drained) stop()
        runCatching { track.release() }
    }
}
