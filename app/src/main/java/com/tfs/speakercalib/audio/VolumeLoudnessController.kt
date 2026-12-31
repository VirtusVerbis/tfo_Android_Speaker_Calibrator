package com.tfs.speakercalib.audio

import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import com.tfs.speakercalib.dsp.CalibrationBridge
import com.tfs.speakercalib.model.PlaybackTuning
import org.json.JSONObject

/**
 * Tracks [AudioManager.STREAM_MUSIC] volume and computes limiter gain / bass shelf taper
 * (upstream loudness-tracker numeric behavior via Chaquopy).
 */
class VolumeLoudnessController(
    private val context: Context,
    private val onApply: (extraInputGainDb: Float, bassShelfDeltaDb: Float?) -> Unit,
) {
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var listening = false
    private var inputGainLinear = 1f
    private var bassShelfNominalDb = 0f
    private var calibrating = false

    fun setCalibrating(active: Boolean) {
        calibrating = active
    }

    fun setFitGains(inputGainLinear: Float, bassShelfGainDb: Float) {
        this.inputGainLinear = inputGainLinear
        this.bassShelfNominalDb = bassShelfGainDb
        if (listening) {
            refresh()
        }
    }

    fun start(tuning: PlaybackTuning) {
        val want = tuning.loudnessCompensation || (tuning.fullerBass && bassShelfNominalDb > 0f)
        if (!want) {
            stop()
            return
        }
        if (!listening) {
            listening = true
            refresh()
        }
    }

    fun stop() {
        listening = false
        onApply(0f, null)
    }

    fun refresh() {
        if (!listening || calibrating) return
        handler.post {
            if (!listening || calibrating) return@post
            val stream = AudioManager.STREAM_MUSIC
            val index = audioManager.getStreamVolume(stream)
            val max = audioManager.getStreamMaxVolume(stream)
            runCatching {
                CalibrationBridge.init(context)
                val volumeDb = JSONObject(
                    CalibrationBridge.mediaVolumeToDb(index, max),
                ).getDouble("volume_db")
                val apply = JSONObject(
                    CalibrationBridge.loudnessApply(
                        volumeDb,
                        true,
                        inputGainLinear.toDouble(),
                        bassShelfNominalDb.toDouble(),
                    ),
                )
                val linear = apply.getDouble("limiter_input_gain_linear").toFloat()
                val extraDb = 20f * kotlin.math.log10(linear.coerceAtLeast(1e-6f) / inputGainLinear.coerceAtLeast(1e-6f))
                val bass = apply.optDouble("bass_shelf_gain_db", bassShelfNominalDb.toDouble()).toFloat()
                val bassDelta = bass - bassShelfNominalDb
                onApply(extraDb, bassDelta)
            }
        }
    }

    fun attachVolumeCallback(tuning: PlaybackTuning) {
        if (!tuning.loudnessCompensation) {
            stop()
            return
        }
        start(tuning)
        handler.removeCallbacks(pollRunnable)
        handler.post(pollRunnable)
    }

    fun detachVolumeCallback() {
        handler.removeCallbacks(pollRunnable)
        stop()
    }

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (listening) {
                refresh()
                handler.postDelayed(this, 250L)
            }
        }
    }
}