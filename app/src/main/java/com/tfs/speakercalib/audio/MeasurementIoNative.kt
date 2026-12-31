package com.tfs.speakercalib.audio

import android.util.Log
import java.io.File

object MeasurementIoNative {
    private const val TAG = "MeasurementIoNative"

    val isLoaded: Boolean by lazy {
        runCatching {
            System.loadLibrary("measurement_io")
            true
        }.getOrElse {
            Log.w(TAG, "measurement_io not loaded", it)
            false
        }
    }

    val isSupported: Boolean
        get() {
            if (!isLoaded) return false
            return runCatching { isSupportedNative() }
                .getOrElse {
                    Log.w(TAG, "isSupportedNative failed", it)
                    false
                }
        }

    fun recordWhilePlaying(
        playbackPcm16: ShortArray,
        outputFile: File,
        recordLeadFrames: Int,
        recordTailFrames: Int,
        sampleRateHz: Int,
        useUnprocessedMic: Boolean,
    ): Boolean {
        if (!isSupported) return false
        return recordWhilePlayingNative(
            playbackPcm16,
            outputFile.absolutePath,
            recordLeadFrames,
            recordTailFrames,
            sampleRateHz,
            useUnprocessedMic,
        )
    }

    @JvmStatic
    private external fun isSupportedNative(): Boolean

    @JvmStatic
    private external fun recordWhilePlayingNative(
        playbackStereo: ShortArray,
        outputPath: String,
        leadFrames: Int,
        tailFrames: Int,
        sampleRate: Int,
        useUnprocessedMic: Boolean,
    ): Boolean
}