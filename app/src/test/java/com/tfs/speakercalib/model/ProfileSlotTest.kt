package com.tfs.speakercalib.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProfileSlotTest {
    @Test
    fun fromLayoutKey_mapsHybrid() {
        assertEquals(ProfileSlot.StereoHybrid, ProfileSlot.fromLayoutKey("stereo_hybrid"))
    }

    @Test
    fun fromSpeakerLayout_autoReturnsNull() {
        assertNull(ProfileSlot.fromSpeakerLayout(SpeakerLayout.Auto))
    }
}