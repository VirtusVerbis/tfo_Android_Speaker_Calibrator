package com.tfs.speakercalib.ui

import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * Formats [verification_report] JSON for the main screen (aligned with upstream
 * verificationSummary in Service.qml).
 */
object CalibrationCheckSummary {
    /** Same thresholds as calibration_optimizer.VERIFICATION_*_DB */
    const val MODEL_WARN_THRESHOLD_DB = 2.0
    const val MODEL_FAIL_THRESHOLD_DB = 4.0

    private const val PLAN_THRESHOLDS_HINT =
        "Pass if ≤ ${MODEL_WARN_THRESHOLD_DB.toInt()} dB from plan; fail if > " +
            "${MODEL_FAIL_THRESHOLD_DB.toInt()} dB."

    private const val ANDROID_CHECK_CAVEAT =
        "On Android, check sweeps may not play through the same session-0 " +
            "correction as normal listening. A fail here does not always mean the profile is wrong."

    data class Formatted(val headline: String, val subtext: String? = null)

    fun format(report: JSONObject): Formatted {
        val verdict = report.optString("verdict", "unknown")
        val note = report.optJSONArray("notes")
            ?.let { arr -> if (arr.length() > 0) arr.optString(0).takeIf { s -> s.isNotBlank() } else null }

        val errors = report.optJSONObject("target_error_db")
        val before = errors.finiteDouble("before")
        val measured = errors.finiteDouble("measured") ?: errors.finiteDouble("after")
        val modelRms = report.optJSONObject("model_error_db").finiteDouble("rms")
        val offPlan = modelRms?.let { "%.1f".format(it) } ?: "—"

        if (verdict == "inconclusive") {
            return Formatted(
                headline = "Check inconclusive",
                subtext = note
                    ?: "The check could not measure cleanly. Retry in a quieter room with the mic still.",
            )
        }

        val headline = when (verdict) {
            "pass" -> {
                if (before != null && measured != null && before > 0.0 && measured < before) {
                    val pct = ((before - measured) / before * 100.0).roundToInt().coerceIn(0, 100)
                    "Check passed · $pct% closer to target · $offPlan dB from plan"
                } else {
                    "Check passed · $offPlan dB from plan"
                }
            }
            "warning" -> "Check warning: ${note ?: "$offPlan dB from plan"}"
            "fail" -> "Check fail: ${note ?: "Off plan by $offPlan dB"}"
            else -> "Check: $verdict"
        }

        val targetLine = if (before != null && measured != null) {
            "Vs target (weighted RMS): ${"%.1f".format(before)} dB uncorrected → " +
                "${"%.1f".format(measured)} dB on check sweep"
        } else {
            null
        }

        val caveat = if (verdict == "fail" && modelRms != null && modelRms >= MODEL_FAIL_THRESHOLD_DB) {
            ANDROID_CHECK_CAVEAT
        } else {
            null
        }

        val subtext = listOfNotNull(targetLine, PLAN_THRESHOLDS_HINT, caveat)
            .joinToString("\n\n")
            .ifBlank { null }
        return Formatted(headline = headline, subtext = subtext)
    }

    private fun JSONObject?.finiteDouble(key: String): Double? {
        if (this == null || !has(key)) return null
        val v = optDouble(key)
        return v.takeIf { it.isFinite() }
    }
}