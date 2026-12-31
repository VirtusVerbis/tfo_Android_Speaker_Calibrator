package com.tfs.speakercalib.ui.chart

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileChartDataParserTest {
    @Test
    fun parse_minimalProfile_extractsSeries() {
        val json = """
            {
              "meta": { "title": "Test phone" },
              "measurement": {
                "frequency_hz": [100.0, 1000.0, 10000.0],
                "level_dbfs": [1.0, 2.0, 3.0],
                "channels": [
                  {
                    "response_db": [0.0, 1.0, 2.0],
                    "uncertainty_db": [0.5, 0.5, 0.5]
                  }
                ]
              },
              "fit": {
                "predicted_response_db": [0.5, 1.5, 2.5],
                "correction_response_db": [0.5, 0.5, 0.5],
                "target": { "aligned_db": [0.4, 1.4, 2.4] }
              }
            }
        """.trimIndent()
        val data = ProfileChartDataParser.parseOrThrow(json)
        assertEquals("Test phone", data.title)
        assertEquals(3, data.frequenciesHz.size)
        assertEquals(1, data.channels.size)
        assertNotNull(data.predictedDb)
        assertNotNull(data.correctionDb)
        assertTrue(data.hasMeasuredChart())
        assertTrue(data.hasCorrectionChart())
    }

    @Test
    fun parseEqualizer_extractsSectionsAndCombined() {
        val json = """
            {
              "frequency_hz": [40.0, 400.0, 4000.0],
              "combined_db": [-1.0, 0.0, 1.0],
              "net_input_gain_db": -1.5,
              "sections": [
                {
                  "shape": "peaking",
                  "frequency_hz": 500.0,
                  "q": 1.2,
                  "gain_db": 2.0,
                  "label": "1",
                  "node": true,
                  "curve_db": [-0.5, 0.5, 1.5]
                }
              ]
            }
        """.trimIndent()
        val eq = ProfileChartDataParser.parseEqualizer(json)
        assertNotNull(eq)
        eq!!
        assertEquals(3, eq.frequenciesHz.size)
        assertEquals(1, eq.sections.size)
        assertEquals(-1.5f, eq.netInputGainDb, 0.01f)
        assertTrue(eq.hasContent())
    }
}