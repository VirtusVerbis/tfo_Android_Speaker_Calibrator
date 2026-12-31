package com.tfs.speakercalib.audio

import android.media.audiofx.DynamicsProcessing
import com.tfs.speakercalib.model.LoudnessMakeup
import kotlin.math.min

/** Upstream-aligned DynamicsProcessing limiter defaults (LSP th=-1 dBFS, atk/lk=15 ms). */
object PlaybackLimiterConfig {
    const val DEFAULT_CEILING_DBFS = -1f
    const val ATTACK_MS = 15f
    const val RELEASE_MS = 120f
    const val RATIO_GENTLE = 12f
    const val RATIO_DEFAULT = 30f
    const val POST_GAIN_DB = 0f
    private const val LINK_GROUP = 0

    fun useMbc(makeup: LoudnessMakeup): Boolean = makeup == LoudnessMakeup.Matched

    fun buildLimiter(ceilingDbfs: Float, makeup: LoudnessMakeup = LoudnessMakeup.Protected): DynamicsProcessing.Limiter {
        val threshold = min(0f, ceilingDbfs)
        val ratio = when (makeup) {
            LoudnessMakeup.Protected -> RATIO_GENTLE
            LoudnessMakeup.Balanced -> RATIO_DEFAULT
            LoudnessMakeup.Matched -> RATIO_DEFAULT
        }
        val release = when (makeup) {
            LoudnessMakeup.Protected -> 180f
            else -> RELEASE_MS
        }
        return DynamicsProcessing.Limiter(
            /* inUse= */ true,
            /* enabled= */ true,
            /* linkGroup= */ LINK_GROUP,
            /* attackTime= */ ATTACK_MS,
            /* releaseTime= */ release,
            /* ratio= */ ratio,
            /* threshold= */ threshold,
            /* postGain= */ POST_GAIN_DB,
        )
    }

    fun buildLimiter(ceilingDbfs: Float): DynamicsProcessing.Limiter =
        buildLimiter(ceilingDbfs, LoudnessMakeup.Protected)
}