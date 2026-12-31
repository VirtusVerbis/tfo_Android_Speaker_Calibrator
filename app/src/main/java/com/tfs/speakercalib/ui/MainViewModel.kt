package com.tfs.speakercalib.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tfs.speakercalib.audio.ResolvedSpeakerLayout
import com.tfs.speakercalib.audio.SpeakerLayoutResolver
import com.tfs.speakercalib.audio.TuningForegroundService
import com.tfs.speakercalib.calibration.CalibrationSession
import com.tfs.speakercalib.calibration.CalibrationState
import com.tfs.speakercalib.data.AppSettingsStore
import com.tfs.speakercalib.data.ProfileRepository
import com.tfs.speakercalib.dsp.CalibrationBridge
import com.tfs.speakercalib.model.LoudnessMakeup
import com.tfs.speakercalib.model.PlaybackTuning
import com.tfs.speakercalib.model.SpeakerLayout
import com.tfs.speakercalib.model.Voicing
import com.tfs.speakercalib.ui.chart.ProfileChartData
import com.tfs.speakercalib.ui.chart.ProfileChartDataParser
import com.tfs.speakercalib.ui.chart.VoicingPreviewCurves
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val settings = AppSettingsStore(application)
    private val profiles = ProfileRepository(application)
    private val calibrationSession = CalibrationSession(application, profiles)

    var layout by mutableStateOf(SpeakerLayout.Auto)
        private set

    var autoManualPick by mutableStateOf<ResolvedSpeakerLayout?>(null)
        private set

    var tuning by mutableStateOf(PlaybackTuning())
        private set

    var profileVoicing by mutableStateOf(Voicing.Neutral)
        private set

    var canRefit by mutableStateOf(false)
        private set

    var pythonStatus by mutableStateOf("Python: not checked")
        private set

    var serviceRunning by mutableStateOf(false)
        private set

    var calibrationState by mutableStateOf<CalibrationState>(CalibrationState.Idle)
        private set

    var activeProfileTitle by mutableStateOf<String?>(null)
        private set

    var activeProfileId by mutableStateOf<String?>(null)
        private set

    var profileRevision by mutableIntStateOf(0)
        private set

    var chartData by mutableStateOf<ProfileChartData?>(null)
        private set

    var chartError by mutableStateOf<String?>(null)
        private set

    var previewComputing by mutableStateOf(false)
        private set

    var refitState by mutableStateOf<RefitState>(RefitState.Idle)
        private set

    private var previewJob: Job? = null

    /** Last profile id + revision we copied bass/loudness/voicing from disk into tuning. */
    private var optionsAdoptedFor: String? = null

    private fun optionsAdoptKey(profileId: String): String = "$profileId#$profileRevision"

    val refitPending: Boolean
        get() = canRefit && tuning.voicing != profileVoicing

    val autoResolved: ResolvedSpeakerLayout
        get() = SpeakerLayoutResolver.resolve(getApplication(), SpeakerLayout.Auto)

    val layoutReady: Boolean
        get() = when (layout) {
            SpeakerLayout.Auto -> {
                val detected = autoResolved
                detected != ResolvedSpeakerLayout.Unresolved || autoManualPick != null
            }
            else -> true
        }

    sealed class RefitState {
        data object Idle : RefitState()
        data object Running : RefitState()
        data class Failed(val message: String) : RefitState()
    }

    init {
        settings.speakerLayout
            .onEach { layout = it }
            .launchIn(viewModelScope)
        settings.playbackTuning
            .onEach { tuning = it }
            .launchIn(viewModelScope)
        settings.activeProfileId
            .onEach { id ->
                activeProfileId = id
                viewModelScope.launch {
                    syncProfileMetadata(id, forceAdopt = false)
                    refreshCharts()
                }
            }
            .launchIn(viewModelScope)
    }

    private suspend fun syncProfileMetadata(id: String?, forceAdopt: Boolean = false) {
        activeProfileTitle = id?.let { profiles.loadProfile(it)?.title }
        val raw = id?.let { profiles.loadProfile(it)?.rawJson }
        if (raw.isNullOrBlank()) {
            canRefit = false
            if (id == null) {
                profileVoicing = tuning.voicing
            }
            optionsAdoptedFor = null
            return
        }
        val root = JSONObject(raw)
        profileVoicing = voicingFromKey(root.optString("voicing", "neutral"))
        val measurement = root.optJSONObject("measurement")
        canRefit = measurement != null &&
            measurement.optJSONObject("quality")?.optBoolean("accepted", false) == true
        val adoptKey = optionsAdoptKey(id!!)
        if (forceAdopt || optionsAdoptedFor != adoptKey) {
            adoptOptionsFromProfile(root)
            optionsAdoptedFor = adoptKey
        }
    }

    private suspend fun adoptOptionsFromProfile(root: JSONObject) {
        val bassFull = root.optString("bass", "normal") == "full"
        val loudness = when (root.optString("loudness", "protected")) {
            "balanced" -> LoudnessMakeup.Balanced
            "matched" -> LoudnessMakeup.Matched
            else -> LoudnessMakeup.Protected
        }
        val voicing = voicingFromKey(root.optString("voicing", "neutral"))
        val next = tuning.copy(
            fullerBass = bassFull,
            loudnessMakeup = loudness,
            voicing = voicing,
        )
        tuning = next
        val persisted = settings.playbackTuning.first()
        if (persisted != next) {
            settings.setPlaybackTuning(next)
        }
    }

    private fun voicingFromKey(key: String): Voicing = when (key) {
        "warm" -> Voicing.Warm
        else -> Voicing.Neutral
    }

    suspend fun loadActiveProfileRaw(): String? = withContext(Dispatchers.IO) {
        val id = activeProfileId ?: settings.activeProfileId.first()
        id?.let { profiles.loadProfile(it)?.rawJson }
    }

    fun refreshCharts() {
        viewModelScope.launch {
            chartError = null
            val raw = loadActiveProfileRaw()
            if (raw.isNullOrBlank()) {
                chartData = null
                return@launch
            }
            val pending = canRefit && tuning.voicing != profileVoicing
            val loaded = withContext(Dispatchers.Default) {
                runCatching {
                    CalibrationBridge.init(getApplication())
                    val bass = CalibrationBridge.bassKey(tuning.fullerBass)
                    val loudness = tuning.loudnessMakeup.toUpstreamKey()
                    val variantJson = CalibrationBridge.chartSeriesForVariant(raw, bass, loudness)
                    val base = ProfileChartDataParser.parseFromVariantJson(variantJson)
                        ?: ProfileChartDataParser.parse(
                            CalibrationBridge.repairChartSeries(raw),
                        )
                        ?: return@runCatching null
                    val previewCombined = if (pending) {
                        runCatching {
                            val previewJson = CalibrationBridge.previewEqualizerChartJson(
                                raw,
                                tuning.voicing.toUpstreamKey(),
                            )
                            ProfileChartDataParser.parseEqualizer(previewJson)?.combinedDb
                        }.getOrNull()
                    } else {
                        null
                    }
                    val eqJson = CalibrationBridge.equalizerChartJson(raw, bass, loudness)
                    val equalizer = ProfileChartDataParser.parseEqualizer(eqJson, previewCombined)
                    base.copy(equalizer = equalizer)
                }.getOrNull()
            }
            if (loaded == null) {
                chartError = "Could not read chart data."
                chartData = null
                return@launch
            }
            chartData = attachVoicingPreview(loaded, raw, pending)
        }
    }

    private suspend fun attachVoicingPreview(
        base: ProfileChartData,
        raw: String,
        pending: Boolean,
    ): ProfileChartData {
        if (!pending) return base.copy(voicingPreview = null)
        return withContext(Dispatchers.Default) {
            val preview = runCatching {
                CalibrationBridge.previewFitCurves(raw, tuning.voicing.toUpstreamKey())
            }.getOrNull() ?: return@withContext base
            val correction = preview.optJSONArray("correction_response_db")?.toFloatArray()
            val predicted = preview.optJSONArray("predicted_response_db")?.toFloatArray()
            if (correction == null) return@withContext base
            base.copy(
                voicingPreview = VoicingPreviewCurves(
                    correctionDb = correction,
                    predictedDb = predicted,
                ),
            )
        }
    }

    private fun org.json.JSONArray.toFloatArray(): FloatArray {
        return FloatArray(length()) { getDouble(it).toFloat() }
    }

    fun scheduleVoicingPreview() {
        previewJob?.cancel()
        if (!refitPending) {
            previewComputing = false
            viewModelScope.launch { refreshCharts() }
            return
        }
        previewComputing = true
        previewJob = viewModelScope.launch {
            delay(400)
            refreshCharts()
            previewComputing = false
        }
    }

    fun onLayoutSelected(value: SpeakerLayout) {
        layout = value
        viewModelScope.launch { settings.setSpeakerLayout(value) }
        if (value != SpeakerLayout.Auto) {
            autoManualPick = null
        }
    }

    fun onAutoManualPick(value: ResolvedSpeakerLayout) {
        autoManualPick = value
    }

    fun updateTuning(block: PlaybackTuning.() -> PlaybackTuning) {
        tuning = tuning.block()
        viewModelScope.launch {
            settings.setPlaybackTuning(tuning)
            if (serviceRunning) {
                TuningForegroundService.applyTuning(getApplication(), tuning)
            }
            refreshCharts()
        }
    }

    fun updateVoicingOnly(value: Voicing) {
        tuning = tuning.copy(voicing = value)
        viewModelScope.launch { settings.setPlaybackTuning(tuning) }
        scheduleVoicingPreview()
    }

    fun onServiceRunningChanged(running: Boolean) {
        serviceRunning = running
    }

    fun checkPython() {
        viewModelScope.launch(Dispatchers.Main.immediate) {
            pythonStatus = runCatching {
                CalibrationBridge.init(getApplication())
                "Python: ${CalibrationBridge.ping()}"
            }.getOrElse { "Python: ${it.message}" }
        }
    }

    fun startService() {
        val ctx = getApplication<Application>()
        TuningForegroundService.start(ctx)
        TuningForegroundService.applyTuning(ctx, tuning)
        TuningForegroundService.reloadProfile(ctx)
        serviceRunning = true
    }

    fun stopService() {
        TuningForegroundService.stop(getApplication())
        serviceRunning = false
    }

    fun refitVoicing() {
        val id = activeProfileId ?: return
        viewModelScope.launch {
            refitState = RefitState.Running
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    CalibrationBridge.init(getApplication())
                    val raw = profiles.loadProfile(id)?.rawJson ?: error("Profile missing")
                    val refitted = CalibrationBridge.refitProfile(
                        raw,
                        tuning.voicing.toUpstreamKey(),
                        CalibrationBridge.bassKey(tuning.fullerBass),
                        tuning.loudnessMakeup.toUpstreamKey(),
                    )
                    val root = JSONObject(refitted)
                    val title = root.optJSONObject("meta")?.optString("title")
                        ?: activeProfileTitle
                        ?: "Profile"
                    val meta = root.optJSONObject("meta") ?: JSONObject()
                    meta.put("title", title)
                    root.put("meta", meta)
                    profiles.updateProfile(id, root.toString())
                        ?: error("Could not save profile")
                    root.toString()
                }
            }
            result.onSuccess {
                profileVoicing = tuning.voicing
                profileRevision++
                refitState = RefitState.Idle
                syncProfileMetadata(id, forceAdopt = true)
                if (serviceRunning) {
                    TuningForegroundService.reloadProfile(getApplication())
                }
                refreshCharts()
            }.onFailure {
                refitState = RefitState.Failed(it.message ?: "Refit failed")
            }
        }
    }

    fun calibrate() {
        if (!layoutReady) {
            calibrationState = CalibrationState.Failed("Select single or dual speakers.")
            return
        }
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            calibrationState = CalibrationState.Running("Starting…")
            TuningForegroundService.setCalibrating(ctx, true)
            if (!serviceRunning) {
                startService()
            }
            val manual = if (layout == SpeakerLayout.Auto) autoManualPick else null
            val profileId = calibrationSession.run(layout, manual, tuning) { state ->
                calibrationState = state
            }
            TuningForegroundService.setCalibrating(ctx, false)
            if (profileId != null) {
                settings.setActiveProfileId(profileId)
                TuningForegroundService.reloadProfile(ctx)
                profileRevision++
                syncProfileMetadata(profileId, forceAdopt = true)
                refreshCharts()
            }
        }
    }
}