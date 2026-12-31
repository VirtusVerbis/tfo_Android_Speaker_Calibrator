package com.tfs.speakercalib.ui.chart

import org.json.JSONArray
import org.json.JSONObject

data class ChannelCurve(
    val responseDb: FloatArray,
    val uncertaintyDb: FloatArray?,
)

data class VoicingPreviewCurves(
    val correctionDb: FloatArray,
    val predictedDb: FloatArray?,
)

data class EqualizerSection(
    val shape: String,
    val frequencyHz: Float,
    val q: Float,
    val gainDb: Float,
    val label: String,
    val node: Boolean,
    val curveDb: FloatArray,
)

data class EqualizerChartData(
    val frequenciesHz: FloatArray,
    val sections: List<EqualizerSection>,
    val combinedDb: FloatArray,
    val netInputGainDb: Float,
    val combinedPreviewDb: FloatArray? = null,
    /** DP session-0 raster (what you hear), when present in chart JSON. */
    val combinedAppliedDb: FloatArray? = null,
) {
    fun hasContent(): Boolean =
        frequenciesHz.size >= 2 && combinedDb.size == frequenciesHz.size && sections.isNotEmpty()
}

data class ProfileChartData(
    val title: String,
    val frequenciesHz: FloatArray,
    val channels: List<ChannelCurve>,
    val referenceDb: Float,
    val predictedDb: FloatArray?,
    val targetAlignedDb: FloatArray?,
    val correctionDb: FloatArray?,
    val voicingPreview: VoicingPreviewCurves? = null,
    val equalizer: EqualizerChartData? = null,
    val filterCenterHz: FloatArray = floatArrayOf(),
    /** High-pass / harmonic knee from fit (matches deep-bass DSP corner). */
    val deepBassCornerHz: Float = 120f,
) {
    fun hasMeasuredChart(): Boolean = frequenciesHz.size >= 2 && channels.isNotEmpty()

    fun hasCorrectionChart(): Boolean =
        correctionDb != null && correctionDb.size >= 2 && frequenciesHz.size >= 2

    fun hasEqualizerChart(): Boolean = equalizer?.hasContent() == true
}

object ProfileChartDataParser {
    fun parse(profileJson: String): ProfileChartData? {
        return runCatching { parseOrThrow(profileJson) }.getOrNull()
    }

    fun parseFromVariantJson(variantProfileJson: String): ProfileChartData? {
        return parse(variantProfileJson)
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
        val filterCenters = fit?.optJSONArray("filters")?.let { filters ->
            FloatArray(filters.length()) { i ->
                filters.getJSONObject(i).getDouble("frequency_hz").toFloat()
            }
        } ?: floatArrayOf()
        val deepBassCorner = harmonicCornerHz(fit)
        return ProfileChartData(
            title = title,
            frequenciesHz = frequencies,
            channels = channels,
            referenceDb = reference,
            predictedDb = predicted?.takeIf { it.size == frequencies.size },
            targetAlignedDb = target?.takeIf { it.size == frequencies.size },
            correctionDb = correction?.takeIf { it.size == frequencies.size },
            filterCenterHz = filterCenters,
            deepBassCornerHz = deepBassCorner,
        )
    }

    private fun harmonicCornerHz(fit: JSONObject?): Float {
        if (fit == null) return 120f
        val highpass = fit.optJSONObject("highpass")
        return highpass
            ?.optDouble("frequency_hz")
            ?.toFloat()
            ?: fit.optDouble("highpass_hz", 120.0).toFloat()
    }

    fun parseEqualizer(json: String, combinedPreviewDb: FloatArray? = null): EqualizerChartData? {
        return runCatching {
            val root = JSONObject(json)
            val frequencies = root.getJSONArray("frequency_hz").toFloatArray()
            val combined = root.getJSONArray("combined_db").toFloatArray()
            val applied = root.optJSONArray("combined_applied_db")?.toFloatArray()
            val net = root.getDouble("net_input_gain_db").toFloat()
            val sectionsJson = root.getJSONArray("sections")
            val sections = mutableListOf<EqualizerSection>()
            for (i in 0 until sectionsJson.length()) {
                val item = sectionsJson.getJSONObject(i)
                sections.add(
                    EqualizerSection(
                        shape = item.getString("shape"),
                        frequencyHz = item.getDouble("frequency_hz").toFloat(),
                        q = item.getDouble("q").toFloat(),
                        gainDb = item.getDouble("gain_db").toFloat(),
                        label = item.getString("label"),
                        node = item.getBoolean("node"),
                        curveDb = item.getJSONArray("curve_db").toFloatArray(),
                    ),
                )
            }
            EqualizerChartData(
                frequenciesHz = frequencies,
                sections = sections,
                combinedDb = combined,
                netInputGainDb = net,
                combinedPreviewDb = combinedPreviewDb?.takeIf { it.size == combined.size },
                combinedAppliedDb = applied?.takeIf { it.size == combined.size },
            )
        }.getOrNull()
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