package com.tfs.speakercalib.audio

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.pow

class DpBandEdgesParityTest {
    @Test
    fun kotlinEdgesMatchPythonFormula() {
        val bandCount = 32
        val ratio = 1000.0 / 20.0
        val pythonEdges = mutableListOf<Double>()
        for (i in 0 until bandCount) {
            pythonEdges.add(20.0 * ratio.pow(i.toDouble() / bandCount))
        }
        pythonEdges.add(20_000.0)
        val kotlinCenters = DynamicsProcessingEngine.dpBandCenterHz(bandCount)
        for (i in kotlinCenters.indices) {
            val centerFromPython =
                kotlin.math.sqrt(pythonEdges[i] * pythonEdges[i + 1]).toFloat()
            assertEquals(
                centerFromPython,
                kotlinCenters[i],
                0.5f,
            )
        }
    }
}