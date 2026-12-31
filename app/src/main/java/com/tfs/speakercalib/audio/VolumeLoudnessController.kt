package com.tfs.speakercalib.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Build
import androidx.core.content.ContextCompat
import android.os.Handler
import android.os.Looper
import com.tfs.speakercalib.dsp.CalibrationBridge
import com.tfs.speakercalib.model.PlaybackTuning
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.log10

/**
 * Tracks [AudioManager.STREAM_MUSIC] volume and computes limiter gain / bass shelf taper
 * (upstream loudness-tracker numeric behavior via Chaquopy).
 */
class VolumeLoudnessController(
    private val context: Context,
    private val onApply: (
        extraInputGainDb: Float,
        bassShelfDeltaDb: Float?,
        contourBandDb: FloatArray?,
    ) -> Unit,
) {
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var listening = false
    private var loudnessCompensationOn = false
    private var volumePollActive = false
    private var volumeReceiverRegistered = false
    private var inputGainLinear = 1f
    private var bassShelfNominalDb = 0f
    private var calibrating = false
    private var lastVolumeIndex = -1
    private var lastSinkDb: Double? = null
    private var ramping = false
    private var skipNextRamp = true

    fun setCalibrating(active: Boolean) {
        calibrating = active
        if (active) {
            cancelRamp()
            // Check/calibrate sweeps must not ride loudness contour or volume ramps.
            onApply(0f, null, null)
        } else if (listening) {
            skipNextRamp = true
            refresh(force = true)
        }
    }

    fun setFitGains(inputGainLinear: Float, bassShelfGainDb: Float) {
        this.inputGainLinear = inputGainLinear
        this.bassShelfNominalDb = bassShelfGainDb
        skipNextRamp = true
        if (listening) {
            refresh(force = true)
        }
    }

    /**
     * Apply loudness contour and/or fuller-bass shelf taper for [tuning].
     * Always pushes DSP when loudness or fuller-bass participation changes.
     */
    fun syncPlaybackTuning(tuning: PlaybackTuning) {
        val wantLoudness = tuning.loudnessCompensation
        val wantFullerShelf = tuning.fullerBass && bassShelfNominalDb > 0f
        if (!wantLoudness && !wantFullerShelf) {
            detachVolumeCallback()
            return
        }
        loudnessCompensationOn = wantLoudness
        if (!listening) {
            listening = true
        }
        skipNextRamp = true
        setVolumePollActive(wantLoudness || wantFullerShelf)
        refresh(force = true)
    }

    fun stop() {
        listening = false
        setVolumePollActive(false)
        cancelRamp()
        lastVolumeIndex = -1
        lastSinkDb = null
        loudnessCompensationOn = false
        onApply(0f, null, null)
    }

    fun refresh(force: Boolean = false) {
        if (!listening || calibrating) return
        if (force) {
            cancelRamp()
        } else if (ramping) {
            return
        }
        handler.post {
            if (!listening || calibrating) return@post
            if (force) {
                cancelRamp()
            } else if (ramping) {
                return@post
            }
            val stream = AudioManager.STREAM_MUSIC
            val index = audioManager.getStreamVolume(stream)
            val max = audioManager.getStreamMaxVolume(stream)
            if (!force && index == lastVolumeIndex) return@post
            runCatching {
                CalibrationBridge.init(context)
                val volumeDb = JSONObject(
                    CalibrationBridge.mediaVolumeToDb(index, max),
                ).getDouble("volume_db")
                val startDb = lastSinkDb
                lastVolumeIndex = index
                if (
                    skipNextRamp || startDb == null ||
                    !loudnessCompensationOn ||
                    kotlin.math.abs(volumeDb - startDb) < 0.01
                ) {
                    skipNextRamp = false
                    applyStep(
                        CalibrationBridge.loudnessApply(
                            volumeDb,
                            loudnessCompensationOn,
                            inputGainLinear.toDouble(),
                            bassShelfNominalDb.toDouble(),
                        ),
                    )
                    lastSinkDb = volumeDb
                } else {
                    val rampJson = CalibrationBridge.loudnessRampSteps(
                        startDb,
                        volumeDb,
                        loudnessCompensationOn,
                        inputGainLinear.toDouble(),
                        bassShelfNominalDb.toDouble(),
                    )
                    val steps = JSONArray(rampJson)
                    runRamp(steps) { lastSinkDb = volumeDb }
                }
            }
        }
    }

    private fun runRamp(steps: JSONArray, onComplete: () -> Unit) {
        cancelRamp()
        if (steps.length() == 0) return
        ramping = true
        var stepIndex = 0
        val advance = object : Runnable {
            override fun run() {
                if (!listening || calibrating) {
                    ramping = false
                    return
                }
                if (stepIndex >= steps.length()) {
                    ramping = false
                    onComplete()
                    return
                }
                applyStep(steps.getJSONObject(stepIndex).toString())
                stepIndex++
                if (stepIndex < steps.length()) {
                    handler.postDelayed(this, RAMP_INTERVAL_MS)
                } else {
                    ramping = false
                    onComplete()
                }
            }
        }
        rampRunnable = advance
        advance.run()
    }

    private var rampRunnable: Runnable? = null

    private fun cancelRamp() {
        rampRunnable?.let { handler.removeCallbacks(it) }
        rampRunnable = null
        ramping = false
    }

    private fun applyStep(applyJson: String) {
        val apply = JSONObject(applyJson)
        val linear = apply.getDouble("limiter_input_gain_linear").toFloat()
        val extraDb = 20f * log10(linear.coerceAtLeast(1e-6f) / inputGainLinear.coerceAtLeast(1e-6f))
        val bass = apply.optDouble("bass_shelf_gain_db", bassShelfNominalDb.toDouble()).toFloat()
        val bassDelta = bass - bassShelfNominalDb
        val contour = if (loudnessCompensationOn) {
            val level = apply.getDouble("loudcomp_volume_db")
            val contourJson = CalibrationBridge.loudnessContourBands(
                level,
                DynamicsProcessingEngine.DEFAULT_BAND_COUNT,
            )
            val arr = JSONObject(contourJson).getJSONArray("gain_db")
            FloatArray(arr.length()) { arr.getDouble(it).toFloat() }
        } else {
            null
        }
        onApply(extraDb, bassDelta, contour)
    }

    fun detachVolumeCallback() {
        setVolumePollActive(false)
        stop()
    }

    private fun setVolumePollActive(active: Boolean) {
        if (active == volumePollActive) return
        volumePollActive = active
        handler.removeCallbacks(pollRunnable)
        if (active) {
            registerVolumeReceiver()
            handler.post(pollRunnable)
        } else {
            unregisterVolumeReceiver()
        }
    }

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action != VOLUME_CHANGED_ACTION) return
            val stream = intent.getIntExtra(EXTRA_VOLUME_STREAM_TYPE, -1)
            if (stream != AudioManager.STREAM_MUSIC) return
            refresh(force = true)
        }
    }

    private fun registerVolumeReceiver() {
        if (volumeReceiverRegistered) return
        val filter = IntentFilter(VOLUME_CHANGED_ACTION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.registerReceiver(
                context.applicationContext,
                volumeReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        } else {
            @Suppress("DEPRECATION")
            context.applicationContext.registerReceiver(volumeReceiver, filter)
        }
        volumeReceiverRegistered = true
    }

    private fun unregisterVolumeReceiver() {
        if (!volumeReceiverRegistered) return
        runCatching { context.applicationContext.unregisterReceiver(volumeReceiver) }
        volumeReceiverRegistered = false
    }

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (volumePollActive && listening) {
                refresh()
                handler.postDelayed(this, POLL_INTERVAL_MS)
            }
        }
    }

    companion object {
        private const val RAMP_INTERVAL_MS = 20L
        /** Fallback poll when broadcast volume intents are sparse on some OEMs. */
        private const val POLL_INTERVAL_MS = 800L
        private const val VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION"
        private const val EXTRA_VOLUME_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE"
    }
}