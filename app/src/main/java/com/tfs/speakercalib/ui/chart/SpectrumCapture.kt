package com.tfs.speakercalib.ui.chart

import android.media.audiofx.Visualizer
import android.util.Log

/**
 * Session-0 spectrum capture for the graphic EQ. Call [start] only while the UI is visible.
 */
class SpectrumCapture(
    private val onBands: (FloatArray) -> Unit,
) {
    private val tag = "SpectrumCapture"
    private var visualizer: Visualizer? = null
    private var smoothed = FloatArray(0)
    @Volatile
    private var scale: SpectrumScale = SpectrumScale.Log
    @Volatile
    private var bandEdges = SpectrumBands.edges(scale)

    val running: Boolean
        get() = visualizer != null

    fun setScale(newScale: SpectrumScale) {
        if (scale == newScale) return
        scale = newScale
        bandEdges = SpectrumBands.edges(newScale)
        smoothed = FloatArray(0)
    }

    fun start(): Boolean {
        if (visualizer != null) return true
        return try {
            val captureRange = Visualizer.getCaptureSizeRange()
            val captureSize = captureRange[1].coerceAtMost(1024).coerceAtLeast(captureRange[0])
            val rate = Visualizer.getMaxCaptureRate().coerceAtMost(20_000)
            val viz = Visualizer(0).apply {
                this.captureSize = captureSize
                setDataCaptureListener(
                    object : Visualizer.OnDataCaptureListener {
                        override fun onWaveFormDataCapture(
                            visualizer: Visualizer?,
                            waveform: ByteArray?,
                            samplingRate: Int,
                        ) = Unit

                        override fun onFftDataCapture(
                            visualizer: Visualizer?,
                            fft: ByteArray?,
                            samplingRate: Int,
                        ) {
                            if (fft == null) return
                            val edges = bandEdges
                            val magnitudes = SpectrumBandMapper.magnitudesFromVisualizerFft(fft)
                            val mapped = SpectrumBandMapper.mapToBands(
                                magnitudes = magnitudes,
                                bandEdgesHz = edges,
                                sampleRateHz = if (samplingRate > 0) samplingRate / 1000 else {
                                    SpectrumBandMapper.DEFAULT_SAMPLE_RATE_HZ
                                },
                            )
                            smoothed = if (smoothed.size == mapped.size) {
                                SpectrumBandMapper.smooth(
                                    smoothed,
                                    mapped,
                                    attack = SpectrumDisplayConfig.BAND_SMOOTH_ATTACK,
                                    release = SpectrumDisplayConfig.BAND_SMOOTH_RELEASE,
                                )
                            } else {
                                mapped
                            }
                            onBands(smoothed.copyOf())
                        }
                    },
                    rate,
                    false,
                    true,
                )
                enabled = true
            }
            visualizer = viz
            true
        } catch (t: Throwable) {
            Log.w(tag, "Visualizer unavailable", t)
            release()
            false
        }
    }

    fun release() {
        runCatching {
            visualizer?.enabled = false
            visualizer?.release()
        }
        visualizer = null
        smoothed = FloatArray(0)
        onBands(FloatArray(SpectrumBands.BAND_COUNT))
    }
}
