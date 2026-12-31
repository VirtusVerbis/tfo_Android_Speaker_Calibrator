package com.tfs.speakercalib.audio

import android.media.audiofx.DynamicsProcessing
import kotlin.math.min

/** Upstream-aligned DynamicsProcessing limiter defaults (LSP th=-1 dBFS, atk/lk=15 ms). */
object PlaybackLimiterConfig {
    const val DEFAULT_CEILING_DBFS = -1f
    const val ATTACK_MS = 15f
    /** AOSP default; upstream reports long release mattered little for LSP tests. */
    const val RELEASE_MS = 120f
    const val RATIO = 30f
    const val POST_GAIN_DB = 0f
    private const val LINK_GROUP = 0

    fun buildLimiter(ceilingDbfs: Float): DynamicsProcessing.Limiter {
        val threshold = min(0f, ceilingDbfs)
        return DynamicsProcessing.Limiter(
            /* inUse= */ true,
            /* enabled= */ true,
            /* linkGroup= */ LINK_GROUP,
            /* attackTime= */ ATTACK_MS,
            /* releaseTime= */ RELEASE_MS,
            /* ratio= */ RATIO,
            /* threshold= */ threshold,
            /* postGain= */ POST_GAIN_DB,
        )
    }

}