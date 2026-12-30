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
}