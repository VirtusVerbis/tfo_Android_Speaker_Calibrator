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
import com.tfs.speakercalib.model.ProfileSlot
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

    val unprocessedMicSupported: Boolean
        get() = audio.unprocessedSupported

    suspend fun run(
        layoutSelection: SpeakerLayout,
        manualWhenAuto: ResolvedSpeakerLayout?,
        tuning: PlaybackTuning,
        onState: (CalibrationState) -> Unit,
        allowNonUnprocessedMic: Boolean = true,
    ): String? = withContext(Dispatchers.IO) {
        try {
            return@withContext runMeasured(
                layoutSelection,
                manualWhenAuto,
                tuning,
                onState,
                allowNonUnprocessedMic,
            )
        } catch (t: Throwable) {
            onState(
                CalibrationState.Failed(
                    t.message ?: "Calibration failed (${t.javaClass.simpleName})",
                ),
            )
            return@withContext null
        }
    }

    private suspend fun runMeasured(
        layoutSelection: SpeakerLayout,
        manualWhenAuto: ResolvedSpeakerLayout?,
        tuning: PlaybackTuning,
        onState: (CalibrationState) -> Unit,
        allowNonUnprocessedMic: Boolean,
    ): String? {
        if (!audio.unprocessedSupported && !allowNonUnprocessedMic) {
            onState(
                CalibrationState.Failed(
                    "This device does not expose an unprocessed microphone. " +
                        "Calibration may be colored by vendor DSP.",
                ),
            )
            return null
        }
        CalibrationBridge.init(context)
        audio.clearWarmupDurationForNewRun()
        onState(CalibrationState.Running("Checking speaker layout…"))
        val auto = SpeakerLayoutResolver.resolve(context, layoutSelection)
        val resolved = when {
            layoutSelection != SpeakerLayout.Auto -> auto
            manualWhenAuto != null && manualWhenAuto != ResolvedSpeakerLayout.Unresolved -> manualWhenAuto
            auto != ResolvedSpeakerLayout.Unresolved -> auto
            else -> {
                onState(CalibrationState.Failed("Choose single or dual speakers before calibrating."))
                return null
            }
        }
        val layoutKey = SpeakerLayoutResolver.toLayoutKey(resolved)

        onState(CalibrationState.Running("Checking room is quiet…"))
        val ambientDb = audio.sampleAmbientRmsDb()
        if (ambientDb > AMBIENT_MAX_DBFS) {
            onState(
                CalibrationState.Failed(
                    "Background noise is high (${"%.0f".format(ambientDb)} dBFS). " +
                        "Move to a quieter room and pause other audio.",
                ),
            )
            return null
        }

        if (MeasurementAudioIo.WARMUP_ENABLED) {
            onState(CalibrationState.Running("Warming up speaker…"))
            audio.playSpeakerWarmup()
        }

        onState(CalibrationState.Running("Finding measurement level…"))
        val levelSearch = LevelSearchRunner(audio, workDir).run()
        val selectedLevel = levelSearch.getDouble("selected_level_dbfs")

        val ioPath = if (audio.prefersAaudio) "AAudio" else "Java AudioTrack/Record"
        onState(CalibrationState.Running("Playing measurement sweeps ($ioPath)…"))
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
            audio.lastCaptureInfo?.let { info ->
                put("io", JSONObject(info.toJsonMap()))
            }
        }

        val quality = measurement.getJSONObject("quality")
        if (!quality.getBoolean("accepted")) {
            val failures = quality.optJSONArray("failures")
            val detail = if (failures != null && failures.length() > 0) {
                failures.optString(0)
            } else {
                quality.optString("verdict", "failed")
            }
            val hint = if (resolved == ResolvedSpeakerLayout.StereoLr) {
                " If speakers are main+earpiece, try layout Dual (main + earpiece)."
            } else {
                ""
            }
            onState(
                CalibrationState.Failed(
                    "Measurement not accepted: $detail. Try a quieter room.$hint",
                ),
            )
            return null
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
        val layoutLabel = ProfileSlot.fromLayoutKey(layoutKey)?.segmentLabel ?: resolved.name
        val title = "${Build.MODEL} · $layoutLabel"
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
        return saved.id
    }

    suspend fun runCheck(
        profileJson: String,
        layoutKey: String,
        selectedLevelDbfs: Double,
        onState: (CalibrationState) -> Unit,
    ): JSONObject? = withContext(Dispatchers.IO) {
        try {
            return@withContext runCheckMeasured(
                profileJson,
                layoutKey,
                selectedLevelDbfs,
                onState,
            )
        } catch (t: Throwable) {
            onState(
                CalibrationState.Failed(
                    t.message ?: "Check failed (${t.javaClass.simpleName})",
                ),
            )
            return@withContext null
        }
    }

    private suspend fun runCheckMeasured(
        profileJson: String,
        layoutKey: String,
        selectedLevelDbfs: Double,
        onState: (CalibrationState) -> Unit,
    ): JSONObject? {
        CalibrationBridge.init(context)
        onState(CalibrationState.Running("Playing check sweeps…"))
        val rate = CalibrationBridge.measurementConstants().getInt("rate_hz")
        val recordLead = CalibrationBridge.measurementConstants().getDouble("record_lead_seconds")
        val program = CalibrationBridge.buildMeasurementProgram(selectedLevelDbfs, layoutKey, rate)
        val stereo = MeasurementAudioIo.pcm16StereoFromBytes(program.pcm16)
        val measureWav = File(workDir, "check.wav")
        audio.recordWhilePlaying(
            stereo,
            measureWav,
            (recordLead * rate).toInt(),
            recordTailFrames = (0.5 * rate).toInt(),
        )
        onState(CalibrationState.Running("Analysing check…"))
        var measurement = CalibrationBridge.analyseMeasurementWav(
            measureWav.absolutePath,
            program.scheduleJson,
            selectedLevelDbfs,
            rate,
            layoutKey,
        )
        audio.lastCaptureInfo?.let { info ->
            measurement = JSONObject(measurement.toString()).apply {
                put("io", JSONObject(info.toJsonMap()))
            }
        }
        val report = CalibrationBridge.checkCalibration(profileJson, measurement.toString())
        return report
    }

    companion object {
        private const val AMBIENT_MAX_DBFS = -42.0
    }
}