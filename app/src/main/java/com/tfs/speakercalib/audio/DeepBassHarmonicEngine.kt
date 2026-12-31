package com.tfs.speakercalib.audio

import android.media.audiofx.BassBoost
import android.util.Log
import kotlin.math.min

/**
 * Session-0 deep-bass enhancement. Uses [BassBoost] where the platform allows;
 * JNI supplies bankstown-style harmonic multiplier scaling from fit parameters.
 */
class DeepBassHarmonicEngine {
    private val tag = "DeepBassHarmonicEngine"
    private var bassBoost: BassBoost? = null
    private var params = DeepBassHarmonicParams(
        strength = 0.65f,
        cornerHz = 120f,
        mult = 0f,
        floorHz = 20f,
        ceilHz = 120f,
        finalHpHz = 120f,
        drive = 1.75f,
        scale = 0.961275f,
        amount = 1.45f,
    )
    private val jniReady: Boolean

    init {
        jniReady = runCatching {
            System.loadLibrary("deep_bass")
            true
        }.getOrElse {
            Log.w(tag, "deep_bass native library not loaded", it)
            false
        }
    }

    private external fun nativeHarmonicMult(mult: Double): Double

    private external fun nativeReferenceRms(
        kneeHz: Double,
        strength: Double,
        drive: Double,
        scale: Double,
        amount: Double,
    ): Double

    fun attach(sessionId: Int): Boolean {
        release()
        return try {
            bassBoost = BassBoost(0, sessionId).apply {
                enabled = true
            }
            true
        } catch (t: Throwable) {
            Log.w(tag, "BassBoost unavailable", t)
            false
        }
    }

    fun setHarmonicParams(newParams: DeepBassHarmonicParams) {
        params = newParams
    }

    @Deprecated("Use setHarmonicParams", ReplaceWith("setHarmonicParams(...)"))
    fun setCornerHz(hz: Float) {
        params = params.copy(cornerHz = hz.coerceIn(40f, 400f))
    }

    @Deprecated("Use setHarmonicParams", ReplaceWith("setHarmonicParams(...)"))
    fun setStrengthScale(scale: Float) {
        params = params.copy(strength = scale.coerceIn(0.2f, 1f))
    }

    fun apply(enabled: Boolean) {
        val fx = bassBoost ?: return
        if (!enabled || params.mult <= 0f) {
            fx.setStrength(0)
            fx.enabled = false
            return
        }
        fx.enabled = true
        val multScale = if (jniReady) {
            runCatching { nativeHarmonicMult(params.mult.toDouble()) }.getOrDefault(params.mult.toDouble())
        } else {
            params.mult.toDouble()
        }
        val ref = if (jniReady) {
            runCatching {
                nativeReferenceRms(
                    params.cornerHz.toDouble(),
                    params.strength.toDouble(),
                    params.drive.toDouble(),
                    params.scale.toDouble(),
                    params.amount.toDouble(),
                )
            }.getOrDefault(0.05)
        } else {
            0.05
        }
        val refGain = (0.04 / ref.coerceAtLeast(0.01)).coerceIn(0.6, 1.4)
        val ceilFactor = (params.ceilHz / 120f).coerceIn(0.75f, 1.25f)
        val base = min(1000, (600 + (200f - params.cornerHz)).toInt().coerceIn(0, 1000))
        val strength = min(
            1000,
            (base * multScale * params.strength * refGain * ceilFactor).toInt(),
        )
        fx.setStrength(strength.toShort())
        Log.d(
            tag,
            "BassBoost strength=$strength mult=${params.mult} corner=${params.cornerHz} ceil=${params.ceilHz}",
        )
    }

    fun release() {
        bassBoost?.release()
        bassBoost = null
    }
}