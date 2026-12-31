package com.tfs.speakercalib.audio

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeakerLayoutResolverTest {
    @Test
    fun stereoHybrid_layoutKey() {
        assertEquals(
            "stereo_hybrid",
            SpeakerLayoutResolver.toLayoutKey(ResolvedSpeakerLayout.StereoHybrid),
        )
    }
}