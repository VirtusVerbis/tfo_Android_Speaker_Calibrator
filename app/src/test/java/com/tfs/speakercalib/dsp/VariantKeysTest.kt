package com.tfs.speakercalib.dsp

import com.tfs.speakercalib.model.LoudnessMakeup
import org.junit.Assert.assertEquals
import org.junit.Test

class VariantKeysTest {
    @Test
    fun bassKey_mapsFullerToggle() {
        assertEquals("full", CalibrationBridge.bassKey(fullerBass = true))
        assertEquals("normal", CalibrationBridge.bassKey(fullerBass = false))
    }

    @Test
    fun makeup_upstreamKeys() {
        assertEquals("protected", LoudnessMakeup.Protected.toUpstreamKey())
        assertEquals("balanced", LoudnessMakeup.Balanced.toUpstreamKey())
        assertEquals("matched", LoudnessMakeup.Matched.toUpstreamKey())
    }
}