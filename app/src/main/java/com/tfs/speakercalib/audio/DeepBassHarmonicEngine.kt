package com.tfs.speakercalib.audio

import android.media.audiofx.BassBoost
import android.util.Log
import kotlin.math.min

/**
 * Session-0 deep-bass enhancement. Uses [BassBoost] where the platform allows;
 * JNI supplies upstream harmonic multiplier scaling.
 */
class DeepBassHarmonicEngine {
    private val tag = "DeepBassHarmonicEngine"
    private var bassBoost: BassBoost? = null
    private var cornerHz = 120f
    private var strengthScale = 0.65f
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

    private external fun nativeHarmonicMult(enabled: Boolean): Double

    private external fun nativeReferenceRms(kneeHz: Double, strength: Double): Double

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

    fun setCornerHz(hz: Float) {
        cornerHz = hz.coerceIn(40f, 400f)
    }

    fun setStrengthScale(scale: Float) {
        strengthScale = scale.coerceIn(0.2f, 1f)
    }

    fun apply(enabled: Boolean) {
        val fx = bassBoost ?: return
        if (!enabled) {
            fx.setStrength(0)
            fx.enabled = false
            return
        }
        fx.enabled = true
        val mult = if (jniReady) {
            runCatching { nativeHarmonicMult(true) }.getOrDefault(1.0)
        } else {
            1.0
        }
        val ref = if (jniReady) {
            runCatching { nativeReferenceRms(cornerHz.toDouble(), strengthScale.toDouble()) }
                .getOrDefault(0.05)
        } else {
            0.05
        }
        val refGain = (0.04 / ref.coerceAtLeast(0.01)).coerceIn(0.6, 1.4)
        val base = min(1000, (600 + (200f - cornerHz)).toInt().coerceIn(0, 1000))
        val strength = min(1000, (base * mult * strengthScale * refGain).toInt())
        fx.setStrength(strength.toShort())
    }

    fun release() {
        bassBoost?.release()
        bassBoost = null
    }
}