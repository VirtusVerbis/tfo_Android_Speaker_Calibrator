package com.tfs.speakercalib.model

/**
 * Mirrors omarchy-speaker-calibrator user toggles (machine-level + active profile options).
 * See upstream LOUDNESS_MODES, VOICINGS, BASS_OPTIONS.
 */
data class PlaybackTuning(
    val calibrationEnabled: Boolean = true,
    val fullerBass: Boolean = false,
    val deepBass: Boolean = true,
    val loudnessCompensation: Boolean = true,
    val loudnessMakeup: LoudnessMakeup = LoudnessMakeup.Protected,
    val voicing: Voicing = Voicing.Neutral,
)

enum class LoudnessMakeup {
    Protected,
    Balanced,
    Matched,
    ;

    fun toUpstreamKey(): String = when (this) {
        Protected -> "protected"
        Balanced -> "balanced"
        Matched -> "matched"
    }
}

enum class Voicing {
    Neutral,
    Warm,
    ;

    fun toUpstreamKey(): String = when (this) {
        Neutral -> "neutral"
        Warm -> "warm"
    }
}