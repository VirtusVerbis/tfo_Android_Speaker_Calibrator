package com.tfs.speakercalib.ui.chart

/**
 * Tunable spectrum analyzer motion. Coefficients apply per Visualizer FFT frame
 * (see [SpectrumCapture]; typically ~20 ms at 20_000 µs capture period).
 *
 * Background peak-hold: lower [peakHoldDecayPerFrame] → slower dim trail fall.
 * Foreground bands: higher [bandSmoothAttack] / [bandSmoothRelease] → snappier bar motion.
 */
object SpectrumDisplayConfig {
    /** Peak-hold background layer fall per FFT tick (normalized 0–1). */
    const val PEAK_HOLD_DECAY_PER_FRAME = 0.004f //0.018f

    /** Live bar blend when level rises (0–1 toward new sample). */
    const val BAND_SMOOTH_ATTACK = 0.55f

    /** Live bar blend when level falls (0–1 toward new sample). */
    const val BAND_SMOOTH_RELEASE = 0.22f
}