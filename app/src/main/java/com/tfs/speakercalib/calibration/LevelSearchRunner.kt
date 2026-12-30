package com.tfs.speakercalib.calibration

import com.tfs.speakercalib.audio.MeasurementAudioIo
import com.tfs.speakercalib.dsp.CalibrationBridge
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class LevelSearchRunner(
    private val audio: MeasurementAudioIo,
    private val workDir: File,
) {
    suspend fun run(): JSONObject {
        val constants = CalibrationBridge.measurementConstants()
        val rate = constants.getInt("rate_hz")
        val attempts = constants.getInt("level_search_attempts")
        val offset = constants.getDouble("level_search_start_offset_db")
        val defaultLevel = constants.getDouble("default_sweep_level_dbfs")
        val bounds = constants.getJSONArray("level_search_bounds_db")
        val low = defaultLevel + bounds.getDouble(0)
        val high = defaultLevel + bounds.getDouble(1)
        val leadSeconds = constants.getDouble("level_probe_lead_seconds")
        val tailSeconds = constants.getDouble("level_probe_tail_seconds")
        val leadFrames = (leadSeconds * rate).toInt()

        var level = defaultLevel + offset
        val trace = JSONArray()
        for (index in 0 until attempts) {
            val pcm = CalibrationBridge.buildLevelProbePcm(level, rate)
            val stereo = MeasurementAudioIo.pcm16StereoFromBytes(pcm)
            val wav = File(workDir, "probe_$index.wav")
            val tailFrames = (tailSeconds * rate).toInt()
            audio.recordWhilePlaying(stereo, wav, leadFrames, tailFrames)
            val probe = CalibrationBridge.analyseLevelProbeWav(wav.absolutePath, rate)
            val step = CalibrationBridge.planProbeStep(level, probe, low, high, trace)
            val attempt = step.getJSONObject("attempt")
            trace.put(attempt)
            if (step.getBoolean("done")) {
                break
            }
            level = step.getDouble("next_level_dbfs")
        }
        return CalibrationBridge.summarizeLevelSearch(trace, low, high)
    }
}