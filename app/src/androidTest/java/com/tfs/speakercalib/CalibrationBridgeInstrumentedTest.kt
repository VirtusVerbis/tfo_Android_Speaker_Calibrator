package com.tfs.speakercalib

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tfs.speakercalib.dsp.CalibrationBridge
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CalibrationBridgeInstrumentedTest {
    @Test
    fun pingPython() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        CalibrationBridge.init(context)
        assertEquals("ok", CalibrationBridge.ping())
    }

    @Test
    fun bypassLevelMatch_flatFit() {
        CalibrationBridge.init(InstrumentationRegistry.getInstrumentation().targetContext)
        val level = CalibrationBridge.bypassLevelMatchDb(
            """{"loudness_loss_db":1.0,"net_input_gain_db":-0.5,"headroom_db":1.0}""",
        )
        assert(level.isFinite())
    }
}