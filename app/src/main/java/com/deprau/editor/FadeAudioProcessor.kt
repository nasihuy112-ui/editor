package com.deprau.editor

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.Buffer
import java.nio.ByteBuffer

/**
 * Volume + fade in + fade out untuk audio PCM 16-bit / float.
 * totalMs = durasi audio setelah dipotong (dipakai untuk menghitung titik fade out).
 */
class FadeAudioProcessor(
    private val volume: Float,
    private val fadeInMs: Long,
    private val fadeOutMs: Long,
    private val totalMs: Long
) : BaseAudioProcessor() {

    private var frames = 0L

    override fun onConfigure(format: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (format.encoding != C.ENCODING_PCM_16BIT && format.encoding != C.ENCODING_PCM_FLOAT) {
            throw AudioProcessor.UnhandledAudioFormatException(format)
        }
        frames = 0L
        return format
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        if (size == 0) return
        val out = replaceOutputBuffer(size)
        val ch = inputAudioFormat.channelCount
        val rate = inputAudioFormat.sampleRate
        val isFloat = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        val frameSize = (if (isFloat) 4 else 2) * ch
        val n = size / frameSize
        for (i in 0 until n) {
            val g = gain(frames, rate)
            for (c in 0 until ch) {
                if (isFloat) {
                    out.putFloat(inputBuffer.getFloat() * g)
                } else {
                    val v = (inputBuffer.getShort() * g).toInt().coerceIn(-32768, 32767)
                    out.putShort(v.toShort())
                }
            }
            frames++
        }
        (inputBuffer as Buffer).position((inputBuffer as Buffer).limit())
        (out as Buffer).flip()
    }

    private fun gain(frame: Long, rate: Int): Float {
        val t = frame * 1000.0 / rate
        var g = volume.toDouble()
        if (fadeInMs > 0 && t < fadeInMs) g *= t / fadeInMs
        if (fadeOutMs > 0) {
            val rem = totalMs - t
            if (rem < fadeOutMs) g *= (rem / fadeOutMs).coerceIn(0.0, 1.0)
        }
        return g.toFloat()
    }
}
