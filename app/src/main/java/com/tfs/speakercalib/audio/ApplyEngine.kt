package com.tfs.speakercalib.audio

import com.tfs.speakercalib.model.PlaybackTuning

/** Pushes an active speaker profile to the system playback path. */
interface ApplyEngine {
    fun attach(): Boolean

    fun apply(
        tuning: PlaybackTuning,
        bypassLevelMatchDb: Float,
        preqCutoffHz: FloatArray?,
        preqGainDb: FloatArray?,
        inputGainDb: Float,
    )

    fun release()
}