package com.tfs.speakercalib.audio

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.pow

/** Mirrors python loudness_contour_band_db_json band count contract. */
class LoudnessContourBandsTest {
    @Test
    fun contourUsesThirtyTwoBands() {
        val bandCount = 32
        val ratio = 1000.0 / 20.0
        val centers = FloatArray(bandCount) { index ->
            val lo = 20.0 * ratio.pow(index.toDouble() / bandCount)
            val hi = 20.0 * ratio.pow((index + 1).toDouble() / bandCount)
            kotlin.math.sqrt(lo * hi).toFloat()
        }
        assertEquals(32, centers.size)
        assertEquals(32, DynamicsProcessingEngine.dpBandCenterHz(32).size)
    }
}