package com.tfs.speakercalib.audio

import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Quiet-check RMS helpers.
 *
 * [rawDbfs] matches the original unprocessed-mic gate: every collected sample,
 * including DC and the recorder startup burst.
 *
 * [processedDbfs] is only for devices without an unprocessed source. It drops
 * the opening settle window and removes DC so vendor capture artifacts are not
 * scored as room noise.
 */
object AmbientRms {
    fun rawDbfs(samples: ShortArray, count: Int): Double {
        if (count <= 0) return SILENCE_DBFS
        var sum = 0.0
        val n = count.coerceAtMost(samples.size)
        for (i in 0 until n) {
            val s = samples[i].toDouble() / Short.MAX_VALUE
            sum += s * s
        }
        if (sum <= 0.0) return SILENCE_DBFS
        val rms = sqrt(sum / n)
        return 20.0 * log10(rms.coerceAtLeast(MIN_RMS))
    }

    fun processedDbfs(samples: ShortArray, count: Int, settleFrames: Int): Double {
        if (count <= 0) return SILENCE_DBFS
        val nTotal = count.coerceAtMost(samples.size)
        val start = if (nTotal > settleFrames) settleFrames.coerceAtLeast(0) else 0
        val n = nTotal - start
        if (n <= 0) return SILENCE_DBFS
        var mean = 0.0
        for (i in start until nTotal) {
            mean += samples[i].toDouble()
        }
        mean /= n
        var sum = 0.0
        for (i in start until nTotal) {
            val s = (samples[i].toDouble() - mean) / Short.MAX_VALUE
            sum += s * s
        }
        if (sum <= 0.0) return SILENCE_DBFS
        val rms = sqrt(sum / n)
        return 20.0 * log10(rms.coerceAtLeast(MIN_RMS))
    }

    private const val SILENCE_DBFS = -120.0
    private const val MIN_RMS = 1e-9
}
