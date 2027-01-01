package com.tfs.speakercalib.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class AmbientRmsTest {
    @Test
    fun rawDbfsTreatsDcOffsetAsLoud() {
        val samples = ShortArray(1024) { 2000 }
        val db = AmbientRms.rawDbfs(samples, samples.size)
        assertTrue("DC offset should read well above the quiet-room gate, got $db", db > -42.0)
    }

    @Test
    fun processedDbfsIgnoresDcOffset() {
        val samples = ShortArray(1024) { 2000 }
        val db = AmbientRms.processedDbfs(samples, samples.size, settleFrames = 0)
        assertEquals(-120.0, db, 0.01)
    }

    @Test
    fun processedDbfsIgnoresStartupBurst() {
        val settle = 200
        val samples = ShortArray(settle + 1024) { index ->
            if (index < settle) 20_000 else 40
        }
        val raw = AmbientRms.rawDbfs(samples, samples.size)
        val processed = AmbientRms.processedDbfs(samples, samples.size, settle)
        assertTrue("startup burst should dominate raw RMS, got $raw", raw > -20.0)
        assertTrue("settled processed RMS should ignore the burst, got $processed", processed < -42.0)
    }

    @Test
    fun processedDbfsStillReportsRealNoise() {
        val samples = ShortArray(2048) { index ->
            (8_000 * sin(2.0 * Math.PI * index / 32.0)).toInt().toShort()
        }
        val db = AmbientRms.processedDbfs(samples, samples.size, settleFrames = 200)
        assertTrue("audible tone should remain above the quiet-room gate, got $db", db > -42.0)
    }

    @Test
    fun emptyCaptureIsSilence() {
        assertEquals(-120.0, AmbientRms.rawDbfs(ShortArray(0), 0), 0.0)
        assertEquals(-120.0, AmbientRms.processedDbfs(ShortArray(8), 0, 4), 0.0)
    }
}
