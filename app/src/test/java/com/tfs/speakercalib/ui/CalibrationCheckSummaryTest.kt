package com.tfs.speakercalib.ui

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CalibrationCheckSummaryTest {
    @Test
    fun format_fail_usesMeasuredNotAfterDb() {
        val report = JSONObject(
            """
            {
              "verdict": "fail",
              "notes": ["The corrected output is 4.2 dB away from what the filters should have produced."],
              "target_error_db": {"before": 5.5, "planned": 1.5, "measured": 2.1},
              "model_error_db": {"rms": 4.2}
            }
            """.trimIndent(),
        )
        val formatted = CalibrationCheckSummary.format(report)
        assertTrue(formatted.headline.startsWith("Check fail:"))
        assertNotNull(formatted.subtext)
        assertTrue(formatted.subtext!!.contains("5.5"))
        assertTrue(formatted.subtext.contains("2.1"))
        assertTrue(formatted.subtext!!.contains("session-0"))
        assertTrue(formatted.subtext!!.contains("Pass if ≤ 2 dB from plan"))
    }

    @Test
    fun format_pass_showsImprovementAndPlanError() {
        val report = JSONObject(
            """
            {
              "verdict": "pass",
              "notes": [],
              "target_error_db": {"before": 10.0, "planned": 2.0, "measured": 5.0},
              "model_error_db": {"rms": 1.2}
            }
            """.trimIndent(),
        )
        val formatted = CalibrationCheckSummary.format(report)
        assertEquals("Check passed · 50% closer to target · 1.2 dB from plan", formatted.headline)
    }

    @Test
    fun format_inconclusive_noNan() {
        val report = JSONObject(
            """
            {
              "verdict": "inconclusive",
              "notes": ["Too few usable frequencies rose above the noise."]
            }
            """.trimIndent(),
        )
        val formatted = CalibrationCheckSummary.format(report)
        assertEquals("Check inconclusive", formatted.headline)
        assertTrue(formatted.subtext!!.contains("noise"))
    }

    @Test
    fun format_fail_noCaveatWhenModelErrorLow() {
        val report = JSONObject(
            """
            {
              "verdict": "fail",
              "notes": ["Regression vs target."],
              "target_error_db": {"before": 2.0, "planned": 1.0, "measured": 3.0},
              "model_error_db": {"rms": 2.0}
            }
            """.trimIndent(),
        )
        val formatted = CalibrationCheckSummary.format(report)
        assertNotNull(formatted.subtext)
        assertTrue(!formatted.subtext!!.contains("session-0"))
    }
}