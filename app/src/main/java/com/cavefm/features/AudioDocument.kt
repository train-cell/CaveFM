package com.cavefm.features

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.cavefm.audio.dsp.WavCodec
import java.io.File
import java.nio.ByteOrder

/** Synchronous on Dispatchers.IO. Never trust a document's size, MIME or duration alone. */
internal fun readAudioDocument(
    context: Context,
    uri: Uri,
): ByteArray {
    val file = File.createTempFile("clip", ".part", context.cacheDir)
    try {
        requireNotNull(context.contentResolver.openInputStream(uri)).use { source ->
            file.outputStream().use { out ->
                val buf = ByteArray(16384)
                var total = 0
                while (true) {
                    val n = source.read(buf)
                    if (n < 0)break
                    total += n
                    require(total <= 8388608)
                    out.write(buf, 0, n)
                }
            }
        }
        val wav =
            file.inputStream().use { input ->
                val id = ByteArray(4)
                input.read(id) == 4 && id.decodeToString() == "RIFF"
            }
        if (wav)return file.readBytes()
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.path)
            val index =
                (0 until extractor.trackCount).first {
                    extractor
                        .getTrackFormat(
                            it,
                        ).getString(MediaFormat.KEY_MIME) == "audio/mpeg"
                }
            extractor.selectTrack(index)
            val format = extractor.getTrackFormat(index)
            val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            require(rate in 8000..48000)
            val codec = MediaCodec.createDecoderByType("audio/mpeg")
            try {
                codec.configure(format, null, null, 0)
                codec.start()
                return decodeMp3(codec, extractor, rate)
            } finally {
                codec.release()
            }
        } finally {
            extractor.release()
        }
    } finally {
        file.delete()
    }
}

private fun decodeMp3(
    codec: MediaCodec,
    extractor: MediaExtractor,
    rate: Int,
): ByteArray {
    val samples = ShortArray(30 * rate)
    var count = 0
    val info = MediaCodec.BufferInfo()
    var fed = false
    val deadline = android.os.SystemClock.elapsedRealtime() + 15000
    while (android.os.SystemClock.elapsedRealtime() < deadline) {
        if (!fed) {
            val index = codec.dequeueInputBuffer(5000)
            if (index >= 0) {
                val size = extractor.readSampleData(requireNotNull(codec.getInputBuffer(index)), 0)
                fed = size < 0
                codec.queueInputBuffer(
                    index,
                    0,
                    size.coerceAtLeast(0),
                    extractor.sampleTime.coerceAtLeast(0),
                    if (fed)MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0,
                )
                if (!fed)extractor.advance()
            }
        }
        val output = codec.dequeueOutputBuffer(info, 5000)
        if (output < 0)continue
        try {
            if (info.size > 0) {
                val fmt = codec.outputFormat
                val channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                require(channels in 1..2 && rate == fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE))
                val pcm = requireNotNull(codec.getOutputBuffer(output)).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                while (pcm.remaining() >= channels) {
                    require(count < samples.size)
                    val left = pcm.get()
                    samples[count++] = if (channels == 1)left else ((left.toInt() + pcm.get()) / 2).toShort()
                }
            }
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                require(count > 0)
                return WavCodec.encode(samples.copyOf(count), rate)
            }
        } finally {
            codec.releaseOutputBuffer(output, false)
        }
    }
    error("Audio conversion timed out")
}
