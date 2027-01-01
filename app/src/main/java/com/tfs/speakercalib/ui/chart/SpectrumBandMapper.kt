package com.tfs.speakercalib.ui.chart

import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max

object SpectrumBandMapper {
    const val DEFAULT_SAMPLE_RATE_HZ = 48_000

    /**
     * Android Visualizer FFT layout: [0]=DC, [1]=Nyquist, then real/imag pairs.
     * Returns magnitude per FFT bin, including DC at index 0.
     */
    fun magnitudesFromVisualizerFft(fft: ByteArray): FloatArray {
        if (fft.size < 2) return floatArrayOf()
        val binCount = fft.size / 2
        val magnitudes = FloatArray(binCount)
        magnitudes[0] = kotlin.math.abs(fft[0].toInt()).toFloat()
        for (bin in 1 until binCount) {
            val realIndex = bin * 2
            val imagIndex = realIndex + 1
            if (imagIndex >= fft.size) break
            val real = fft[realIndex].toInt().toFloat()
            val imag = fft[imagIndex].toInt().toFloat()
            magnitudes[bin] = hypot(real, imag)
        }
        return magnitudes
    }

    fun mapToLogBands(
        magnitudes: FloatArray,
        bandEdgesHz: FloatArray,
        sampleRateHz: Int = DEFAULT_SAMPLE_RATE_HZ,
    ): FloatArray = mapToBands(magnitudes, bandEdgesHz, sampleRateHz)

    fun mapToBands(
        magnitudes: FloatArray,
        bandEdgesHz: FloatArray,
        sampleRateHz: Int = DEFAULT_SAMPLE_RATE_HZ,
        floorDb: Float = -60f,
    ): FloatArray {
        val bandCount = (bandEdgesHz.size - 1).coerceAtLeast(0)
        val out = FloatArray(bandCount)
        if (magnitudes.isEmpty() || bandCount == 0) return out
        val nyquist = sampleRateHz / 2f
        val binHz = nyquist / magnitudes.size.coerceAtLeast(1)
        val sums = FloatArray(bandCount)
        val counts = IntArray(bandCount)
        for (bin in magnitudes.indices) {
            val hz = (bin * binHz).coerceAtLeast(1f)
            val band = bandIndexForHz(hz, bandEdgesHz) ?: continue
            sums[band] += magnitudes[bin]
            counts[band] += 1
        }
        var peak = 1e-6f
        val averages = FloatArray(bandCount)
        for (i in 0 until bandCount) {
            averages[i] = if (counts[i] > 0) sums[i] / counts[i] else 0f
            peak = max(peak, averages[i])
        }
        val floor = floorDb.coerceAtMost(-1f)
        for (i in 0 until bandCount) {
            if (averages[i] <= 0f) {
                out[i] = 0f
                continue
            }
            val db = (20f * log10(averages[i] / peak)).coerceIn(floor, 0f)
            out[i] = ((db - floor) / -floor).coerceIn(0f, 1f)
        }
        return out
    }

    /**
     * Peak-hold with slow decay. Foreground [current] immediately raises a peak;
     * otherwise the peak falls by [decay] but never below the live value.
     */
    fun updatePeaks(
        peaks: FloatArray,
        current: FloatArray,
        decay: Float = SpectrumDisplayConfig.PEAK_HOLD_DECAY_PER_FRAME,
    ): FloatArray {
        val size = current.size
        val out = FloatArray(size)
        for (i in 0 until size) {
            val live = current[i].coerceIn(0f, 1f)
            val held = peaks.getOrElse(i) { 0f }
            out[i] = if (live >= held) live else max(live, held - decay)
        }
        return out
    }

    fun smooth(
        previous: FloatArray,
        next: FloatArray,
        attack: Float = SpectrumDisplayConfig.BAND_SMOOTH_ATTACK,
        release: Float = SpectrumDisplayConfig.BAND_SMOOTH_RELEASE,
    ): FloatArray {
        val size = minOf(previous.size, next.size)
        val out = FloatArray(next.size)
        for (i in next.indices) {
            if (i >= size) {
                out[i] = next[i]
                continue
            }
            val coeff = if (next[i] > previous[i]) attack else release
            out[i] = previous[i] + (next[i] - previous[i]) * coeff
        }
        return out
    }

    private fun bandIndexForHz(hz: Float, edges: FloatArray): Int? {
        if (hz < edges.first() || hz > edges.last()) return null
        for (i in 0 until edges.size - 1) {
            val last = i == edges.size - 2
            if (hz >= edges[i] && (hz < edges[i + 1] || (last && hz <= edges[i + 1]))) {
                return i
            }
        }
        return null
    }
}
