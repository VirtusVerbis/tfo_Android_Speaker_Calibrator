package com.tfs.speakercalib.audio

import org.json.JSONObject

/** Bankstown-style harmonic path settings mapped to session-0 BassBoost proxy. */
data class DeepBassHarmonicParams(
    val strength: Float,
    val cornerHz: Float,
    val mult: Float,
    val floorHz: Float,
    val ceilHz: Float,
    val finalHpHz: Float,
    val drive: Float,
    val scale: Float,
    val amount: Float,
) {
    companion object {
        fun fromJson(obj: JSONObject): DeepBassHarmonicParams = DeepBassHarmonicParams(
            strength = obj.optDouble("strength", 0.65).toFloat(),
            cornerHz = obj.optDouble("corner_hz", 120.0).toFloat(),
            mult = obj.optDouble("mult", 0.0).toFloat(),
            floorHz = obj.optDouble("floor_hz", 20.0).toFloat(),
            ceilHz = obj.optDouble("ceil_hz", 120.0).toFloat(),
            finalHpHz = obj.optDouble("final_hp_hz", 120.0).toFloat(),
            drive = obj.optDouble("drive", 1.75).toFloat(),
            scale = obj.optDouble("scale", 0.961275).toFloat(),
            amount = obj.optDouble("amount", 1.45).toFloat(),
        )
    }
}