package com.tfs.speakercalib.calibration

import android.content.Context
import android.os.Build
import com.tfs.speakercalib.audio.MeasurementAudioIo
import com.tfs.speakercalib.audio.ResolvedSpeakerLayout
import com.tfs.speakercalib.audio.SpeakerLayoutResolver
import com.tfs.speakercalib.data.ProfileRepository
import com.tfs.speakercalib.dsp.CalibrationBridge
import com.tfs.speakercalib.model.LoudnessMakeup
import com.tfs.speakercalib.model.PlaybackTuning
import com.tfs.speakercalib.model.SpeakerLayout
import com.tfs.speakercalib.model.Voicing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

sealed class CalibrationState {
    data object Idle : CalibrationState()
    data class Running(val message: String) : CalibrationState()
    data class Failed(val message: String) : CalibrationState()
    data class Succeeded(val profileId: String, val title: String) : CalibrationState()
}

class CalibrationSession(
    private val context: Context,
    private val profiles: ProfileRepository,
) {
    private val audio = MeasurementAudioIo(context)
    private val workDir = File(context.cacheDir, "measurement").apply { mkdirs() }

    suspend fun run(
        layoutSelection: SpeakerLayout,
        manualWhenAuto: ResolvedSpeakerLayout?,
        tuning: PlaybackTuning,
        onState: (CalibrationState) -> Unit,
    ): String? = withContext(Dispatchers.IO) {
        CalibrationBridge.init(context)
        onState(CalibrationState.Running("Checking speaker layout…"))
        val auto = SpeakerLayoutResolver.resolve(context, layoutSelection)
        val resolved = when {
            layoutSelection != SpeakerLayout.Auto -> auto
            manualWhenAuto != null && manualWhenAuto != ResolvedSpeakerLayout.Unresolved -> manualWhenAuto
            auto != ResolvedSpeakerLayout.Unresolved -> auto
            else -> {
                onState(CalibrationState.Failed("Choose single or dual speakers before calibrating."))
                return@withContext null
            }
        }
        val layoutKey = SpeakerLayoutResolver.toLayoutKey(resolved)

        onState(CalibrationState.Running("Finding measurement level…"))
        val levelSearch = LevelSearchRunner(audio, workDir).run()
        val selectedLevel = levelSearch.getDouble("selected_level_dbfs")

        onState(CalibrationState.Running("Playing measurement sweeps…"))
        val constants = CalibrationBridge.measurementConstants()
        val rate = constants.getInt("rate_hz")
        val recordLead = constants.getDouble("record_lead_seconds")
        val program = CalibrationBridge.buildMeasurementProgram(selectedLevel, layoutKey, rate)
        val stereo = MeasurementAudioIo.pcm16StereoFromBytes(program.pcm16)
        val measureWav = File(workDir, "measurement.wav")
        val leadFrames = (recordLead * rate).toInt()
        audio.recordWhilePlaying(
            stereo,
            measureWav,
            leadFrames,
            recordTailFrames = (0.75 * rate).toInt(),
        )

        onState(CalibrationState.Running("Analysing capture…"))
        var measurement = CalibrationBridge.analyseMeasurementWav(
            measureWav.absolutePath,
            program.scheduleJson,
            selectedLevel,
            rate,
            layoutKey,
        )
        measurement = JSONObject(measurement.toString()).apply {
            put("level_search", levelSearch)
        }

        val quality = measurement.getJSONObject("quality")
        if (!quality.getBoolean("accepted")) {
            val reason = quality.optString("verdict", "failed")
            onState(CalibrationState.Failed("Measurement not accepted ($reason). Try a quieter room."))
            return@withContext null
        }

        onState(CalibrationState.Running("Fitting protective EQ…"))
        val device = JSONObject()
            .put("manufacturer", Build.MANUFACTURER)
            .put("model", Build.MODEL)
            .put("speaker_layout", layoutKey)
        val profile = CalibrationBridge.fitProfile(
            measurement,
            tuning.voicing.toUpstreamKey(),
            tuning.loudnessMakeup.toUpstreamKey(),
            if (tuning.fullerBass) "full" else "normal",
            layoutKey,
            device,
        )
        val title = "${Build.MODEL} · ${resolved.name}"
        val withMeta = JSONObject(profile.toString()).apply {
            put(
                "meta",
                JSONObject()
                    .put("title", title)
                    .put("pinned", false),
            )
        }
        val saved = profiles.saveProfile(title, withMeta.toString(), layoutKey)
        onState(CalibrationState.Succeeded(saved.id, title))
        saved.id
    }
}