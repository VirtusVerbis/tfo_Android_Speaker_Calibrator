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

    /** Called from [com.tfs.speakercalib.SpeakerCalibApplication] after [PyApplication] starts Python. */
    fun markReadyAfterPlatformStart() {
        check(Python.isStarted()) { "PyApplication did not start Python" }
    }

    /**
     * Ensures the Android Python platform is running. Startup must happen on the main thread;
     * with [com.chaquo.python.android.PyApplication] that occurs in Application.onCreate.
     */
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

    fun repairChartSeries(profileJson: String): String {
        return module().callAttr("chart_series_json", profileJson).toString()
    }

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