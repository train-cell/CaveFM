package com.cavefm.audio.dsp

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt

/** Zero-dependency RIFF/WAVE PCM16 codec plus resample + stereo upmix. */
object WavCodec {
    fun encode(
        samples: ShortArray,
        sampleRate: Int,
        channels: Int = 1,
    ): ByteArray {
        val bitsPerSample = 16
        val blockAlign = channels * bitsPerSample / 8
        val byteRate = sampleRate * blockAlign
        val dataSize = samples.size * 2
        val buffer = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put("RIFF".toByteArray(Charsets.US_ASCII))
        buffer.putInt(36 + dataSize)
        buffer.put("WAVE".toByteArray(Charsets.US_ASCII))
        buffer.put("fmt ".toByteArray(Charsets.US_ASCII))
        buffer.putInt(16)
        buffer.putShort(1) // PCM
        buffer.putShort(channels.toShort())
        buffer.putInt(sampleRate)
        buffer.putInt(byteRate)
        buffer.putShort(blockAlign.toShort())
        buffer.putShort(bitsPerSample.toShort())
        buffer.put("data".toByteArray(Charsets.US_ASCII))
        buffer.putInt(dataSize)
        for (s in samples) buffer.putShort(s)
        return buffer.array()
    }

    fun decode(bytes: ByteArray): DecodedWav {
        require(bytes.size >= 44) { "WAV too short" }
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        require(String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF") { "Not a RIFF file" }
        require(String(bytes, 8, 4, Charsets.US_ASCII) == "WAVE") { "Not a WAVE file" }
        buffer.position(12)
        var channels = 1
        var sampleRate = 0
        var dataOffset = -1
        var dataSize = 0
        while (buffer.remaining() >= 8) {
            val chunkStart = buffer.position()
            val chunkId = String(bytes, chunkStart, 4, Charsets.US_ASCII)
            buffer.position(chunkStart + 4)
            val chunkSize = buffer.int
            require(chunkSize in 0..buffer.remaining()) { "Invalid WAV chunk size" }
            when (chunkId) {
                "fmt " -> {
                    buffer.position(chunkStart + 8)
                    require(chunkSize >= 16 && buffer.short.toInt() == 1) { "Expected PCM" }
                    channels = buffer.short.toInt()
                    sampleRate = buffer.int
                    require(sampleRate in 8000..192000 && channels in 1..2)
                    require(buffer.getShort(chunkStart + 22).toInt() == 16) { "Expected PCM16" }
                }
                "data" -> {
                    dataOffset = chunkStart + 8
                    dataSize = chunkSize
                }
            }
            buffer.position(chunkStart + 8 + chunkSize + (chunkSize % 2))
        }
        require(sampleRate > 0 && dataSize > 0 && dataSize % (channels * 2) == 0)
        require(dataOffset in 0 until bytes.size) { "No data chunk" }
        val sampleCount = dataSize / 2
        val samples = ShortArray(sampleCount)
        for (i in 0 until sampleCount) {
            samples[i] = buffer.getShort(dataOffset + i * 2)
        }
        return DecodedWav(samples, sampleRate, channels)
    }

    /** Linear resample; used for 24k -> 48k playback upsampling. */
    fun resample(
        samples: ShortArray,
        fromRate: Int,
        toRate: Int,
    ): ShortArray {
        if (fromRate == toRate || samples.isEmpty()) return samples
        val ratio = fromRate.toDouble() / toRate.toDouble()
        val outLength = (samples.size / ratio).roundToInt().coerceAtLeast(1)
        val out = ShortArray(outLength)
        for (i in 0 until outLength) {
            val srcPos = i * ratio
            val idx = srcPos.toInt()
            val frac = (srcPos - idx).toFloat()
            val a = samples[idx].toFloat()
            val b = if (idx + 1 < samples.size) samples[idx + 1].toFloat() else a
            out[i] = (a + (b - a) * frac).roundToInt().toShort()
        }
        return out
    }

    fun upmixToStereo(mono: ShortArray): ShortArray {
        val out = ShortArray(mono.size * 2)
        for (i in mono.indices) {
            out[i * 2] = mono[i]
            out[i * 2 + 1] = mono[i]
        }
        return out
    }

    data class DecodedWav(
        val samples: ShortArray,
        val sampleRate: Int,
        val channels: Int,
    ) {
        val durationSec: Float get() = if (sampleRate <= 0) 0f else samples.size.toFloat() / (sampleRate * channels)
    }

    /** Peak amplitude 0..1, used by tests and the live meter. */
    fun peak(samples: ShortArray): Float {
        var max = 0
        for (s in samples) max = maxOf(max, abs(s.toInt()))
        return max / 32768f
    }
}
