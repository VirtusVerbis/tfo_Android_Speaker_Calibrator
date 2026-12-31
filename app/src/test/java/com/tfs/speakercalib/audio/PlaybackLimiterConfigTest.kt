package com.tfs.speakercalib.audio

import com.tfs.speakercalib.model.LoudnessMakeup
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackLimiterConfigTest {
    @Test
    fun mbcOnlyForMatchedMakeup() {
        assertFalse(PlaybackLimiterConfig.useMbc(LoudnessMakeup.Protected))
        assertFalse(PlaybackLimiterConfig.useMbc(LoudnessMakeup.Balanced))
        assertTrue(PlaybackLimiterConfig.useMbc(LoudnessMakeup.Matched))
    }
}