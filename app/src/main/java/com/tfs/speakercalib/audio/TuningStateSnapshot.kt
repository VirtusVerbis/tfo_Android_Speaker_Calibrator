package com.tfs.speakercalib.audio

/** Last known FGS apply state (updated by [TuningForegroundService], read by UI). */
data class TuningStateSnapshot(
    val serviceRunning: Boolean,
    val speakerCorrectionAttached: Boolean,
    val mbcActive: Boolean,
)