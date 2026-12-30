package com.tfs.speakercalib.ui.chart

import org.json.JSONArray
import org.json.JSONObject

data class ChannelCurve(
    val responseDb: FloatArray,
    val uncertaintyDb: FloatArray?,
)

data class ProfileChartData(
    val title: String,
    val frequenciesHz: FloatArray,
    val channels: List<ChannelCurve>,
    val referenceDb: Float,
    val predictedDb: FloatArray?,
    val targetAlignedDb: FloatArray?,
    val correctionDb: FloatArray?,
) {
    fun hasMeasuredChart(): Boolean = frequenciesHz.size >= 2 && channels.isNotEmpty()

    fun hasCorrectionChart(): Boolean =
        correctionDb != null && correctionDb.size >= 2 && frequenciesHz.size >= 2
}

object ProfileChartDataParser {
    fun parse(profileJson: String): ProfileChartData? {
        return runCatching { parseOrThrow(profileJson) }.getOrNull()
    }

    fun parseOrThrow(profileJson: String): ProfileChartData {
        val root = JSONObject(profileJson)
        val title = root.optJSONObject("meta")?.optString("title")
            ?: root.optString("created_at", "Profile")
        val measurement = root.getJSONObject("measurement")
        val frequencies = measurement.getJSONArray("frequency_hz").toFloatArray()
        val channelsJson = measurement.optJSONArray("channels") ?: JSONArray()
        val channels = mutableListOf<ChannelCurve>()
        for (i in 0 until channelsJson.length()) {
            val ch = channelsJson.getJSONObject(i)
            val response = ch.optJSONArray("response_db")?.toFloatArray()
                ?: ch.optJSONArray("level_dbfs")?.toFloatArray()
            if (response != null && response.size == frequencies.size) {
                val uncertainty = ch.optJSONArray("uncertainty_db")?.toFloatArray()
                channels.add(ChannelCurve(response, uncertainty))
            }
        }
        if (channels.isEmpty()) {
            val level = measurement.optJSONArray("level_dbfs")?.toFloatArray()
            if (level != null && level.size == frequencies.size) {
                channels.add(ChannelCurve(level, null))
            }
        }
        val reference = computeReference(frequencies, channels)
        val fit = root.optJSONObject("fit")
        val predicted = fit?.optJSONArray("predicted_response_db")?.toFloatArray()
        val target = fit?.optJSONObject("target")?.optJSONArray("aligned_db")?.toFloatArray()
            ?: fit?.optJSONArray("aligned_target_db")?.toFloatArray()
        val correction = fit?.optJSONArray("correction_response_db")?.toFloatArray()
        return ProfileChartData(
            title = title,
            frequenciesHz = frequencies,
            channels = channels,
            referenceDb = reference,
            predictedDb = predicted?.takeIf { it.size == frequencies.size },
            targetAlignedDb = target?.takeIf { it.size == frequencies.size },
            correctionDb = correction?.takeIf { it.size == frequencies.size },
        )
    }

    private fun computeReference(frequencies: FloatArray, channels: List<ChannelCurve>): Float {
        val refs = mutableListOf<Float>()
        for (channel in channels) {
            for (i in frequencies.indices) {
                val hz = frequencies[i]
                if (hz in 250f..1000f) {
                    refs.add(channel.responseDb[i])
                }
            }
        }
        if (refs.isEmpty()) return 0f
        refs.sort()
        return refs[refs.size / 2]
    }

    private fun JSONArray.toFloatArray(): FloatArray {
        return FloatArray(length()) { i -> getDouble(i).toFloat() }
    }
}