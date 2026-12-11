package com.sdm.plus.player

import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Listens to the sound the player is about to play (no microphone permission needed) and turns it into
 * what the music visualizer draws: [spectrum] (bass → treble, 0..1), [wave] (the sound's shape, -1..1)
 * and [level] (loudness). Analysis runs only while [enabled].
 */
@UnstableApi
class AudioTap : TeeAudioProcessor.AudioBufferSink {
    companion object {
        const val BANDS = 48
        const val WAVE = 256
        private const val N = 1024
    }

    @Volatile var enabled = false
    @Volatile var spectrum = FloatArray(BANDS); private set
    @Volatile var wave = FloatArray(WAVE); private set
    @Volatile var level = 0f; private set
    @Volatile var updatedAt = 0L; private set

    private var channels = 2
    private var encoding = C.ENCODING_PCM_16BIT
    private var rate = 44100
    private val ring = FloatArray(N)
    private var pos = 0
    private val re = FloatArray(N)
    private val im = FloatArray(N)
    private val window = FloatArray(N) { (0.5 - 0.5 * cos(2 * PI * it / (N - 1))).toFloat() }
    private var edges = bandEdges()

    /** Log-spaced band edges (as FFT bins) from 40 Hz to 16 kHz. */
    private fun bandEdges(): IntArray {
        val lo = 40.0; val hi = min(16000.0, rate / 2.0 - 1)
        return IntArray(BANDS + 1) { i ->
            val f = lo * (hi / lo).pow(i.toDouble() / BANDS)
            (f * N / rate).toInt().coerceIn(1, N / 2 - 1)
        }
    }

    override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
        rate = sampleRateHz.takeIf { it > 0 } ?: 44100
        channels = channelCount.coerceAtLeast(1)
        this.encoding = encoding
        edges = bandEdges()
        pos = 0
    }

    override fun handleBuffer(buffer: ByteBuffer) {
        if (!enabled) return
        val b = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        when (encoding) {
            C.ENCODING_PCM_16BIT -> while (b.remaining() >= 2 * channels) {
                var s = 0f
                repeat(channels) { s += b.short / 32768f }
                push(s / channels)
            }
            C.ENCODING_PCM_FLOAT -> while (b.remaining() >= 4 * channels) {
                var s = 0f
                repeat(channels) { s += b.float }
                push(s / channels)
            }
            else -> return
        }
        analyze()
    }

    private fun push(v: Float) {
        ring[pos] = v
        pos = (pos + 1) % N
    }

    private fun analyze() {
        // Latest N samples, oldest first, windowed.
        var peak = 0f
        var sum = 0f
        for (i in 0 until N) {
            val v = ring[(pos + i) % N]
            re[i] = v * window[i]
            im[i] = 0f
            sum += v * v
            peak = max(peak, kotlin.math.abs(v))
        }
        fft(re, im)
        val out = FloatArray(BANDS)
        for (bnd in 0 until BANDS) {
            val a = edges[bnd]; val z = max(edges[bnd + 1], a + 1)
            var m = 0f
            for (k in a until z) m = max(m, sqrt(re[k] * re[k] + im[k] * im[k]))
            val db = 20 * log10((m * 4f / N).coerceAtLeast(1e-6f))
            // -66 dB … -6 dB → 0 … 1, treble lifted a little (music has less energy up there)
            val lift = 1f + bnd / BANDS.toFloat() * 0.35f
            out[bnd] = (((db + 66f) / 60f) * lift).coerceIn(0f, 1f)
        }
        val w = FloatArray(WAVE)
        val step = N / WAVE
        for (i in 0 until WAVE) w[i] = ring[(pos + N - WAVE * step + i * step) % N]
        spectrum = out
        wave = w
        level = (sqrt(sum / N) * 3f).coerceIn(0f, 1f)
        updatedAt = System.nanoTime()
    }

    /** In-place radix-2 FFT. */
    private fun fft(x: FloatArray, y: FloatArray) {
        val n = x.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { val t = x[i]; x[i] = x[j]; x[j] = t; val u = y[i]; y[i] = y[j]; y[j] = u }
        }
        var len = 2
        while (len <= n) {
            val ang = -2 * PI / len
            val wr = cos(ang).toFloat(); val wi = sin(ang).toFloat()
            var i = 0
            while (i < n) {
                var cr = 1f; var ci = 0f
                for (k in 0 until len / 2) {
                    val a = i + k; val b = a + len / 2
                    val tr = x[b] * cr - y[b] * ci
                    val ti = x[b] * ci + y[b] * cr
                    x[b] = x[a] - tr; y[b] = y[a] - ti
                    x[a] += tr; y[a] += ti
                    val ncr = cr * wr - ci * wi
                    ci = cr * wi + ci * wr; cr = ncr
                }
                i += len
            }
            len = len shl 1
        }
    }
}
