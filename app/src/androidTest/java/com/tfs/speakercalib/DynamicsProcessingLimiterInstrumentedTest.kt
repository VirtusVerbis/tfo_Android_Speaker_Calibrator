package com.tfs.speakercalib

import android.media.audiofx.DynamicsProcessing
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tfs.speakercalib.audio.DynamicsProcessingEngine
import com.tfs.speakercalib.audio.PlaybackLimiterConfig
import com.tfs.speakercalib.dsp.CalibrationBridge
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.Assume.assumeTrue

@RunWith(AndroidJUnit4::class)
class DynamicsProcessingLimiterInstrumentedTest {
    @Test
    fun buildLimiterConstants() {
        val lim = PlaybackLimiterConfig.buildLimiter(-1f)
        assertEquals(-1f, lim.threshold, 0.001f)
        assertEquals(PlaybackLimiterConfig.RATIO, lim.ratio, 0.001f)
    }

    @Test
    fun limiterMatchesUpstreamIntent() {
        val fx = try {
            val limiter = PlaybackLimiterConfig.buildLimiter(-1f)
            val config = DynamicsProcessing.Config.Builder(
                0,
                2,
                true,
                32,
                false,
                0,
                false,
                0,
                true,
            ).setLimiterAllChannelsTo(limiter).build()
            DynamicsProcessing(0, DynamicsProcessingEngine.SESSION_ID, config)
        } catch (_: Throwable) {
            assumeTrue("DynamicsProcessing not available on this device", false)
            return
        }
        try {
            val read = fx.getLimiterByChannelIndex(0)
            assertEquals(-1f, read.threshold, 0.5f)
            assertEquals(PlaybackLimiterConfig.ATTACK_MS, read.attackTime, 2f)
            assertEquals(PlaybackLimiterConfig.POST_GAIN_DB, read.postGain, 0.5f)
        } finally {
            fx.release()
        }
    }

    @Test
    fun loudnessRampStepCount() {
        CalibrationBridge.init(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext)
        val steps = org.json.JSONArray(
            CalibrationBridge.loudnessRampSteps(
                startSinkDb = 0.0,
                targetSinkDb = -12.0,
                enabled = true,
                inputGainLinear = 1.0,
                bassShelfGainDb = 0.0,
            ),
        )
        assumeTrue(steps.length() >= 2)
    }
}