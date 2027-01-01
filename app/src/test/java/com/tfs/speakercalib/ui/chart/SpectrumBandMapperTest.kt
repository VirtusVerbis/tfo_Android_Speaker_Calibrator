package com.tfs.speakercalib.ui.chart

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class SpectrumBandMapperTest {
    @Test
    fun visualizerFftMagnitudesUseRealImagPairs() {
        val fft = ByteArray(16)
        fft[0] = 10
        fft[1] = 3
        fft[2] = 6
        fft[3] = 8
        val magnitudes = SpectrumBandMapper.magnitudesFromVisualizerFft(fft)
        assertEquals(8, magnitudes.size)
        assertEquals(10f, magnitudes[0], 0.001f)
        assertEquals(hypot(6f, 8f), magnitudes[1], 0.001f)
    }

    @Test
    fun mapsEnergyIntoSixtyFourLogBands() {
        val edges = SpectrumBands.edges(SpectrumScale.Log)
        val magnitudes = FloatArray(256)
        val sampleRate = 48_000
        val binHz = (sampleRate / 2f) / magnitudes.size
        val targetHz = 1_000f
        val bin = (targetHz / binHz).toInt().coerceIn(1, magnitudes.lastIndex)
        val binFrequencyHz = bin * binHz
        magnitudes[bin] = 80f
        val bands = SpectrumBandMapper.mapToBands(magnitudes, edges, sampleRate)
        assertEquals(64, bands.size)
        val peakIndex = bands.indices.maxBy { bands[it] }
        assertTrue(binFrequencyHz >= edges[peakIndex] && binFrequencyHz <= edges[peakIndex + 1])
        assertTrue(bands[peakIndex] > 0.5f)
    }

    @Test
    fun logAndMelEdgesCoverFullAudibleRange() {
        val log = SpectrumBands.edges(SpectrumScale.Log)
        val mel = SpectrumBands.edges(SpectrumScale.Mel)
        assertEquals(65, log.size)
        assertEquals(65, mel.size)
        assertEquals(20f, log.first(), 0.01f)
        assertEquals(20_000f, log.last(), 0.01f)
        assertEquals(20f, mel.first(), 0.01f)
        assertEquals(20_000f, mel.last(), 0.01f)
        val logMidBands = (0 until 64).count { i ->
            val center = (log[i] + log[i + 1]) / 2f
            center in 500f..2_000f
        }
        val melMidBands = (0 until 64).count { i ->
            val center = (mel[i] + mel[i + 1]) / 2f
            center in 500f..2_000f
        }
        assertTrue(melMidBands > logMidBands)
    }

    @Test
    fun dbMappingKeepsQuietBandsVisible() {
        val edges = SpectrumBands.edges(SpectrumScale.Log)
        val magnitudes = FloatArray(256)
        val sampleRate = 48_000
        val binHz = (sampleRate / 2f) / magnitudes.size
        val loudBin = (1_000f / binHz).toInt().coerceIn(1, magnitudes.lastIndex)
        val quietBin = (200f / binHz).toInt().coerceIn(1, magnitudes.lastIndex)
        magnitudes[loudBin] = 100f
        magnitudes[quietBin] = 10f
        val bands = SpectrumBandMapper.mapToBands(magnitudes, edges, sampleRate)
        val quietIndex = bands.indices.maxBy { index ->
            val center = (edges[index] + edges[index + 1]) / 2f
            if (center in 120f..280f) bands[index] else -1f
        }
        assertTrue(bands[quietIndex] > 0.2f)
        assertTrue(bands[quietIndex] < 1f)
    }

    @Test
    fun peakHoldRisesImmediatelyAndDecaysSlowly() {
        val risen = SpectrumBandMapper.updatePeaks(
            peaks = floatArrayOf(0.2f, 0.8f),
            current = floatArrayOf(0.9f, 0.3f),
            decay = 0.1f,
        )
        assertEquals(0.9f, risen[0], 0.0001f)
        assertEquals(0.7f, risen[1], 0.0001f)

        val floored = SpectrumBandMapper.updatePeaks(
            peaks = floatArrayOf(0.35f),
            current = floatArrayOf(0.3f),
            decay = 0.1f,
        )
        assertEquals(0.3f, floored[0], 0.0001f)
    }

    @Test
    fun smoothingMovesTowardNextFrame() {
        val previous = floatArrayOf(0f, 1f)
        val next = floatArrayOf(1f, 0f)
        val smoothed = SpectrumBandMapper.smooth(previous, next, attack = 0.5f, release = 0.5f)
        assertEquals(0.5f, smoothed[0], 0.0001f)
        assertEquals(0.5f, smoothed[1], 0.0001f)
    }
}
