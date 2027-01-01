package com.tfs.speakercalib.ui.chart

import com.tfs.speakercalib.audio.DynamicsProcessingEngine
import com.tfs.speakercalib.model.LoudnessMakeup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GraphicEqSnapshotBuilderTest {
    private val bandCount = DynamicsProcessingEngine.DEFAULT_BAND_COUNT
    private val centers = DynamicsProcessingEngine.dpBandCenterHz(bandCount)
    private val cutoffs = GraphicEqSnapshot.bandEdges(bandCount).copyOfRange(1, bandCount + 1)

    @Test
    fun snapshotUsesThirtyTwoBands() {
        val snapshot = sampleSnapshot(loudnessEnabled = true, makeup = LoudnessMakeup.Protected)
        assertEquals(32, snapshot.bandCount)
        assertEquals(32, snapshot.preEqDb.size)
        assertEquals(32, snapshot.postEqDb.size)
        assertEquals(32, snapshot.deepBassDb.size)
        assertEquals(32, snapshot.mbcBandIndex.size)
    }

    @Test
    fun postEqIsZeroWhenLoudnessOff() {
        val snapshot = sampleSnapshot(loudnessEnabled = false, makeup = LoudnessMakeup.Protected)
        snapshot.postEqDb.forEach { gain ->
            assertEquals(0f, gain, 0.0001f)
        }
    }

    @Test
    fun postEqKeepsContourWhenLoudnessOn() {
        val snapshot = sampleSnapshot(loudnessEnabled = true, makeup = LoudnessMakeup.Protected)
        assertTrue(snapshot.postEqDb.any { it > 0.1f })
    }

    @Test
    fun mbcTintOnlyWhenMatched() {
        val protectedSnap = sampleSnapshot(loudnessEnabled = true, makeup = LoudnessMakeup.Protected)
        assertFalse(protectedSnap.mbcActive)
        protectedSnap.mbcBandIndex.forEach { assertEquals(-1, it) }

        val matchedSnap = sampleSnapshot(loudnessEnabled = true, makeup = LoudnessMakeup.Matched)
        assertTrue(matchedSnap.mbcActive)
        assertTrue(matchedSnap.mbcBandIndex.any { it == 0 })
        assertTrue(matchedSnap.mbcBandIndex.any { it == 1 })
    }

    @Test
    fun deepBassOnlyLiftsLowBandsWhenEnabled() {
        val on = sampleSnapshot(
            loudnessEnabled = false,
            makeup = LoudnessMakeup.Protected,
            deepBassEnabled = true,
        )
        val off = sampleSnapshot(
            loudnessEnabled = false,
            makeup = LoudnessMakeup.Protected,
            deepBassEnabled = false,
        )
        assertTrue(on.deepBassDb.first() > 0f)
        assertEquals(0f, on.deepBassDb.last(), 0.0001f)
        off.deepBassDb.forEach { assertEquals(0f, it, 0.0001f) }
    }

    private fun sampleSnapshot(
        loudnessEnabled: Boolean,
        makeup: LoudnessMakeup,
        deepBassEnabled: Boolean = true,
    ): GraphicEqSnapshot {
        val pre = FloatArray(bandCount) { index -> if (index < 8) -2f else 1f }
        val post = FloatArray(bandCount) { 1.2f }
        return GraphicEqSnapshotBuilder.build(
            centersHz = centers,
            cutoffsHz = cutoffs,
            preEqDb = pre,
            bassShelfDeltaDb = null,
            postEqDb = post,
            loudnessEnabled = loudnessEnabled,
            inputGainDb = -1.5f,
            deepBassEnabled = deepBassEnabled,
            deepBassCornerHz = 120f,
            deepBassCeilHz = 120f,
            deepBassStrength = 0.65f,
            makeup = makeup,
            mbcAttached = true,
            limiterCeilingDbfs = -1f,
            calibrationEnabled = true,
            hasProfile = true,
        )
    }
}
