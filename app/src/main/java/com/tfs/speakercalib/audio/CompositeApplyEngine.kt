package com.tfs.speakercalib.audio

import android.content.Context
import com.tfs.speakercalib.model.PlaybackTuning

class CompositeApplyEngine(context: Context) : ApplyEngine {
    private val dynamics = DynamicsProcessingEngine(context)
    private val deepBass = DeepBassHarmonicEngine()
    private val loudness = VolumeLoudnessController(context) { extraDb, bassShelf ->
        dynamics.setLoudnessExtras(extraDb, bassShelf)
    }

    override fun attach(): Boolean {
        val ok = dynamics.attach()
        if (ok) {
            deepBass.attach(DynamicsProcessingEngine.SESSION_ID)
        }
        return ok
    }

    fun loudnessController(): VolumeLoudnessController = loudness

    fun setDeepBassCornerHz(hz: Float) {
        deepBass.setCornerHz(hz)
    }

    fun setFitGainsForLoudness(inputGainLinear: Float, bassShelfGainDb: Float) {
        loudness.setFitGains(inputGainLinear, bassShelfGainDb)
    }

    fun setCalibrating(calibrating: Boolean) {
        loudness.setCalibrating(calibrating)
    }

    override fun apply(
        tuning: PlaybackTuning,
        bypassLevelMatchDb: Float,
        preqCutoffHz: FloatArray?,
        preqGainDb: FloatArray?,
        inputGainDb: Float,
    ) {
        dynamics.apply(
            tuning = tuning,
            bypassLevelMatchDb = bypassLevelMatchDb,
            preqCutoffHz = preqCutoffHz,
            preqGainDb = preqGainDb,
            inputGainDb = inputGainDb,
        )
        deepBass.apply(tuning.deepBass)
        if (tuning.loudnessCompensation) {
            loudness.attachVolumeCallback(tuning)
        } else {
            loudness.detachVolumeCallback()
            if (tuning.fullerBass) {
                loudness.start(tuning)
            }
        }
    }

    override fun release() {
        loudness.detachVolumeCallback()
        deepBass.release()
        dynamics.release()
    }
}