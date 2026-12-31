package com.tfs.speakercalib.audio

/** Metadata from the most recent [MeasurementAudioIo.recordWhilePlaying] call. */
data class MeasurementCaptureInfo(
    val backend: String,
    val unprocessedRequested: Boolean,
    val sampleRateHz: Int,
    val captureFrames: Int,
    val warmupMs: Int = 0,
) {
    fun toJsonMap(): Map<String, Any> = mapOf(
        "backend" to backend,
        "unprocessed_requested" to unprocessedRequested,
        "sample_rate_hz" to sampleRateHz,
        "capture_frames" to captureFrames,
        "warmup_ms" to warmupMs,
    )
}