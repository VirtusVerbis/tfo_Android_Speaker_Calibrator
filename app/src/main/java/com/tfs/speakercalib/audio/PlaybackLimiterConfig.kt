package com.tfs.speakercalib.audio

import android.media.audiofx.DynamicsProcessing
import android.util.Log
import com.tfs.speakercalib.model.LoudnessMakeup
import kotlin.math.min

/** Upstream-aligned DynamicsProcessing limiter and MBC defaults (LSP th=-1 dBFS, atk/lk=15 ms). */
object PlaybackLimiterConfig {
    private const val TAG = "PlaybackLimiterConfig"

    const val DEFAULT_CEILING_DBFS = -1f
    const val ATTACK_MS = 15f
    const val RELEASE_MS = 120f
    const val RATIO_GENTLE = 12f
    const val RATIO_DEFAULT = 30f
    const val POST_GAIN_DB = 0f
    private const val LINK_GROUP = 0

    const val MBC_BAND_COUNT = 2
    private const val MBC_CROSSOVER_LOW_HZ = 250f
    private const val MBC_CROSSOVER_HIGH_HZ = 2_000f
    private const val MBC_ATTACK_MS = 8f
    private const val MBC_RELEASE_MS = 100f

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

    fun buildMbcStage(enabled: Boolean): DynamicsProcessing.Mbc =
        DynamicsProcessing.Mbc(/* inUse= */ true, /* enabled= */ enabled, /* bandCount= */ MBC_BAND_COUNT)

    /** Apply per-band MBC; gentle bypass unless [LoudnessMakeup.Matched]. */
    fun applyMbcBands(fx: DynamicsProcessing, makeup: LoudnessMakeup) {
        val active = useMbc(makeup)
        val low = mbcBand(
            cutoffHz = MBC_CROSSOVER_LOW_HZ,
            thresholdDb = if (active) -24f else 2f,
            ratio = if (active) 2.5f else 1f,
        )
        val high = mbcBand(
            cutoffHz = MBC_CROSSOVER_HIGH_HZ,
            thresholdDb = if (active) -16f else 2f,
            ratio = if (active) 3.5f else 1f,
        )
        fx.setMbcBandAllChannelsTo(0, low)
        fx.setMbcBandAllChannelsTo(1, high)
        Log.d(TAG, "MBC bands updated (makeup=$makeup active=$active)")
    }

    private fun mbcBand(cutoffHz: Float, thresholdDb: Float, ratio: Float): DynamicsProcessing.MbcBand =
        DynamicsProcessing.MbcBand(
            /* enabled= */ true,
            /* cutoffFrequency= */ cutoffHz,
            /* attackTime= */ MBC_ATTACK_MS,
            /* releaseTime= */ MBC_RELEASE_MS,
            /* ratio= */ ratio,
            /* threshold= */ thresholdDb,
            /* kneeWidth= */ 6f,
            /* noiseGateThreshold= */ -80f,
            /* expanderRatio= */ 1f,
            /* preGain= */ 0f,
            /* postGain= */ 0f,
        )
}