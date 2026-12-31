package com.tfs.speakercalib.dsp

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

object CalibrationBridge {
    private val startLock = Any()

    fun init(context: Context) {
        if (Python.isStarted()) return
        val appContext = context.applicationContext
        if (Looper.myLooper() == Looper.getMainLooper()) {
            startOnMainThread(appContext)
            return
        }
        synchronized(startLock) {
            if (Python.isStarted()) return
            val latch = CountDownLatch(1)
            var error: Throwable? = null
            Handler(Looper.getMainLooper()).post {
                try {
                    startOnMainThread(appContext)
                } catch (t: Throwable) {
                    error = t
                } finally {
                    latch.countDown()
                }
            }
            check(latch.await(30, TimeUnit.SECONDS)) { "Timed out starting Python on main thread" }
            error?.let { throw it }
        }
    }

    private fun startOnMainThread(appContext: Context) {
        synchronized(startLock) {
            if (!Python.isStarted()) {
                Python.start(AndroidPlatform(appContext))
            }
        }
    }

    private fun module() = Python.getInstance().getModule("android_bridge")

    fun ping(): String = module().callAttr("ping").toString()

    fun measurementConstants(): JSONObject =
        JSONObject(module().callAttr("measurement_constants_json").toString())

    fun bypassLevelMatchDb(fitJson: String): Double {
        val out = module().callAttr("bypass_level_match_json", fitJson).toString()
        return JSONObject(out).getDouble("level_match_db")
    }

    fun buildLevelProbePcm(levelDbfs: Double, rateHz: Int): ByteArray {
        val out = JSONObject(
            module().callAttr("build_level_probe_program_json", levelDbfs, rateHz).toString(),
        )
        return android.util.Base64.decode(out.getString("pcm16_base64"), android.util.Base64.DEFAULT)
    }

    fun buildMeasurementProgram(
        levelDbfs: Double,
        layoutKey: String,
        rateHz: Int,
    ): MeasurementProgram {
        val out = JSONObject(
            module().callAttr("build_measurement_program_json", levelDbfs, layoutKey, rateHz)
                .toString(),
        )
        val pcm = android.util.Base64.decode(out.getString("pcm16_base64"), android.util.Base64.DEFAULT)
        return MeasurementProgram(
            rateHz = out.getInt("rate_hz"),
            scheduleJson = out.getJSONArray("schedule").toString(),
            pcm16 = pcm,
        )
    }

    fun analyseLevelProbeWav(path: String, rateHz: Int): JSONObject =
        JSONObject(module().callAttr("analyse_level_probe_wav_json", path, rateHz).toString())

    fun planProbeStep(
        levelDbfs: Double,
        probe: JSONObject,
        low: Double,
        high: Double,
        trace: JSONArray,
    ): JSONObject {
        val bounds = JSONArray().put(low).put(high).toString()
        return JSONObject(
            module().callAttr(
                "plan_probe_step_json",
                levelDbfs,
                probe.toString(),
                bounds,
                trace.toString(),
            ).toString(),
        )
    }

    fun summarizeLevelSearch(trace: JSONArray, low: Double, high: Double): JSONObject {
        val bounds = JSONArray().put(low).put(high).toString()
        return JSONObject(
            module().callAttr("summarize_level_search_json", trace.toString(), bounds).toString(),
        )
    }

    fun analyseMeasurementWav(
        path: String,
        scheduleJson: String,
        levelDbfs: Double,
        rateHz: Int,
        layoutKey: String,
    ): JSONObject = JSONObject(
        module().callAttr(
            "analyse_measurement_wav_json",
            path,
            scheduleJson,
            levelDbfs,
            rateHz,
            layoutKey,
        ).toString(),
    )

    fun dpBandEdgesJson(bandCount: Int): JSONObject =
        JSONObject(module().callAttr("dp_band_edges_json", bandCount).toString())

    fun fitProfile(
        measurement: JSONObject,
        voicing: String,
        loudness: String,
        bass: String,
        layoutKey: String,
        device: JSONObject,
    ): JSONObject = JSONObject(
        module().callAttr(
            "fit_profile_json",
            measurement.toString(),
            voicing,
            loudness,
            bass,
            layoutKey,
            device.toString(),
        ).toString(),
    )

    fun refitProfile(profileJson: String, voicing: String, bass: String?, loudness: String?): String {
        return module().callAttr(
            "refit_profile_json",
            profileJson,
            voicing,
            bass,
            loudness,
        ).toString()
    }

    fun previewFitCurves(profileJson: String, voicing: String): JSONObject =
        JSONObject(module().callAttr("preview_fit_curves_json", profileJson, voicing).toString())

    fun previewVoicingCharts(profileJson: String, voicing: String): JSONObject =
        JSONObject(module().callAttr("preview_voicing_charts_json", profileJson, voicing).toString())

    fun effectiveFitJson(profileJson: String, bass: String, loudness: String): String =
        module().callAttr("effective_fit_json", profileJson, bass, loudness).toString()

    fun chartSeriesForVariant(profileJson: String, bass: String, loudness: String): String =
        module().callAttr("chart_series_for_variant_json", profileJson, bass, loudness).toString()

    fun equalizerChartJson(profileJson: String, bass: String, loudness: String): String =
        module().callAttr("equalizer_chart_json", profileJson, bass, loudness).toString()

    fun previewEqualizerChartJson(profileJson: String, voicing: String): String =
        module().callAttr("preview_equalizer_chart_json", profileJson, voicing).toString()

    fun repairChartSeries(profileJson: String): String {
        return module().callAttr("chart_series_json", profileJson).toString()
    }

    fun loudnessApply(
        sinkVolumeDb: Double,
        enabled: Boolean,
        inputGainLinear: Double,
        bassShelfGainDb: Double,
    ): String = module().callAttr(
        "loudness_apply_json",
        sinkVolumeDb,
        enabled,
        inputGainLinear,
        bassShelfGainDb,
    ).toString()

    fun loudnessRampSteps(
        startSinkDb: Double,
        targetSinkDb: Double,
        enabled: Boolean,
        inputGainLinear: Double,
        bassShelfGainDb: Double,
    ): String = module().callAttr(
        "loudness_ramp_steps_json",
        startSinkDb,
        targetSinkDb,
        enabled,
        inputGainLinear,
        bassShelfGainDb,
    ).toString()

    fun loudnessContourBands(loudcompVolumeDb: Double, bandCount: Int): String =
        module().callAttr(
            "loudness_contour_band_db_json",
            loudcompVolumeDb,
            bandCount,
        ).toString()

    fun deepBassStrength(fitJson: String, measurementQualityJson: String?): JSONObject =
        deepBassHarmonicParams(fitJson, measurementQualityJson)

    fun deepBassHarmonicParams(fitJson: String, measurementQualityJson: String?): JSONObject {
        val out = module().callAttr(
            "deep_bass_harmonic_params_json",
            fitJson,
            measurementQualityJson,
            true,
        )
        return JSONObject(out.toString())
    }

    fun measurementMidbandRmse(measurementAJson: String, measurementBJson: String): JSONObject =
        JSONObject(
            module().callAttr(
                "measurement_midband_rmse_json",
                measurementAJson,
                measurementBJson,
            ).toString(),
        )

    fun checkCalibration(profileJson: String, measurementJson: String): JSONObject =
        JSONObject(module().callAttr(
            "check_calibration_json",
            profileJson,
            measurementJson,
        ).toString())

    fun improveProfileFromCheck(profileJson: String, checkJson: String): String =
        module().callAttr(
            "improve_profile_from_check_json",
            profileJson,
            checkJson,
        ).toString()

    fun mediaVolumeToDb(volumeIndex: Int, maxIndex: Int): String =
        module().callAttr("media_volume_to_db_json", volumeIndex, maxIndex).toString()

    fun dpPreqGains(fitJson: String, bandCount: Int, rateHz: Int): DpPreqGains {
        val out = JSONObject(
            module().callAttr("dp_preq_gains_json", fitJson, bandCount, rateHz).toString(),
        )
        val cutoffs = out.getJSONArray("cutoff_hz")
        val gains = out.getJSONArray("gain_db")
        return DpPreqGains(
            cutoffHz = FloatArray(cutoffs.length()) { cutoffs.getDouble(it).toFloat() },
            gainDb = FloatArray(gains.length()) { gains.getDouble(it).toFloat() },
        )
    }

    fun bassKey(fullerBass: Boolean): String = if (fullerBass) "full" else "normal"

    data class MeasurementProgram(
        val rateHz: Int,
        val scheduleJson: String,
        val pcm16: ByteArray,
    )

    data class DpPreqGains(
        val cutoffHz: FloatArray,
        val gainDb: FloatArray,
    )
}