package com.tfs.speakercalib.audio

import android.content.Context
import com.tfs.speakercalib.model.PlaybackTuning

class CompositeApplyEngine(context: Context) : ApplyEngine {
    private val dynamics = DynamicsProcessingEngine(context)
    private val deepBass = DeepBassHarmonicEngine()
    private val loudness = VolumeLoudnessController(context) { extraDb, bassShelf, contour ->
        dynamics.setLoudnessExtras(extraDb, bassShelf, contour)
    }
    private var calibrating = false

    override fun attach(): Boolean {
        val ok = dynamics.attach()
        if (ok) {
            deepBass.attach(DynamicsProcessingEngine.SESSION_ID)
        }
        return ok
    }

    fun loudnessController(): VolumeLoudnessController = loudness

    fun setLimiterCeilingDbfs(db: Float) {
        dynamics.setLimiterCeilingDbfs(db)
    }

    fun setChannelTrimDb(left: Float, right: Float) {
        dynamics.setChannelTrimDb(left, right)
    }

    fun ensureDynamicsAttached(): Boolean {
        if (dynamics.attached) return true
        return dynamics.attach().also { ok ->
            if (ok) deepBass.attach(DynamicsProcessingEngine.SESSION_ID)
        }
    }

    val dynamicsMbcActive: Boolean
        get() = dynamics.mbcEnabled

    val speakerCorrectionAttached: Boolean
        get() = dynamics.attached

    fun setDeepBassHarmonicParams(params: DeepBassHarmonicParams) {
        deepBass.setHarmonicParams(params)
    }

    fun setDeepBassCornerHz(hz: Float) {
        deepBass.setCornerHz(hz)
    }

    fun setDeepBassStrength(strength: Float) {
        deepBass.setStrengthScale(strength)
    }

    fun setFitGainsForLoudness(inputGainLinear: Float, bassShelfGainDb: Float) {
        loudness.setFitGains(inputGainLinear, bassShelfGainDb)
    }

    fun setCalibrating(active: Boolean) {
        calibrating = active
        loudness.setCalibrating(active)
        if (active) {
            deepBass.apply(enabled = false)
        }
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
        if (!calibrating) {
            deepBass.apply(tuning.deepBass)
            loudness.syncPlaybackTuning(tuning)
        }
    }

    override fun release() {
        loudness.detachVolumeCallback()
        deepBass.release()
        dynamics.release()
    }
}