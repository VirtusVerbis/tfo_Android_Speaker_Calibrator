package com.tfs.speakercalib.ui

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tfs.speakercalib.audio.ResolvedSpeakerLayout
import com.tfs.speakercalib.audio.SpeakerLayoutResolver
import com.tfs.speakercalib.audio.TuningForegroundService
import com.tfs.speakercalib.audio.TuningStateSnapshot
import com.tfs.speakercalib.calibration.CalibrationSession
import com.tfs.speakercalib.calibration.CalibrationState
import com.tfs.speakercalib.data.AppSettingsStore
import com.tfs.speakercalib.data.ProfileRepository
import com.tfs.speakercalib.dsp.CalibrationBridge
import com.tfs.speakercalib.model.LoudnessMakeup
import com.tfs.speakercalib.model.PlaybackTuning
import com.tfs.speakercalib.model.ProfileSlot
import com.tfs.speakercalib.model.ProfileSlotUiState
import com.tfs.speakercalib.model.SpeakerLayout
import com.tfs.speakercalib.model.Voicing
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import com.tfs.speakercalib.ui.chart.ProfileChartData
import com.tfs.speakercalib.ui.chart.ProfileChartDataParser
import com.tfs.speakercalib.ui.chart.VoicingPreviewCurves
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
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

    var speakerCorrectionAttached by mutableStateOf(false)
        private set

    var mbcActive by mutableStateOf(false)
        private set

    private val tuningStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != TuningForegroundService.ACTION_TUNING_STATE) return
            applyTuningSnapshot(TuningForegroundService.applySnapshotTo(intent))
        }
    }

    var calibrationState by mutableStateOf<CalibrationState>(CalibrationState.Idle)
        private set

    var activeProfileTitle by mutableStateOf<String?>(null)
        private set

    var activeProfileId by mutableStateOf<String?>(null)
        private set

    var profileSlots by mutableStateOf<List<ProfileSlotUiState>>(emptyList())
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

    var checkStatus by mutableStateOf<String?>(null)
        private set

    var checkStatusSubtext by mutableStateOf<String?>(null)
        private set

    var checkRunning by mutableStateOf(false)
        private set

    var acknowledgeProcessedMicRisk by mutableStateOf(false)
        private set

    /** Louder (makeup) stored in the active profile JSON (`loudness` field). */
    var profileSavedLoudnessMakeup by mutableStateOf<LoudnessMakeup?>(null)
        private set

    var makeupSaveMessage by mutableStateOf<String?>(null)
        private set

    val makeupDirtyForProfile: Boolean
        get() = activeProfileId != null &&
            profileSavedLoudnessMakeup != null &&
            tuning.loudnessMakeup != profileSavedLoudnessMakeup

    private var lastCheckVerdict: String? = null

    val canImproveFromCheck: Boolean
        get() = lastCheckVerdict == "pass" || lastCheckVerdict == "warning"

    val unprocessedMicSupported: Boolean
        get() = calibrationSession.unprocessedMicSupported

    private var previewJob: Job? = null
    private var chartJob: Job? = null
    private var refitJob: Job? = null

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

    companion object {
        private const val REFIT_TIMEOUT_MS = 4 * 60 * 1000L
        private const val VOICING_PREVIEW_DEBOUNCE_MS = 400L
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
                    refreshProfileSlots()
                }
            }
            .launchIn(viewModelScope)
        viewModelScope.launch {
            refreshProfileSlots()
        }
        ContextCompat.registerReceiver(
            application,
            tuningStateReceiver,
            IntentFilter(TuningForegroundService.ACTION_TUNING_STATE),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        refreshTuningStateFromSystem()
    }

    override fun onCleared() {
        runCatching { getApplication<Application>().unregisterReceiver(tuningStateReceiver) }
        super.onCleared()
    }

    /** Call when main screen is shown (e.g. after back from Diagnostics). */
    fun refreshTuningStateFromSystem() {
        var running = TuningForegroundService.isForegroundRunning(getApplication())
        TuningForegroundService.peekCachedState()?.let { snap ->
            running = snap.serviceRunning || running
            applyTuningSnapshot(snap.copy(serviceRunning = running))
        } ?: run {
            serviceRunning = running
            if (!running) {
                speakerCorrectionAttached = false
                mbcActive = false
            }
        }
        if (running) {
            TuningForegroundService.requestTuningStateSync(getApplication())
        }
    }

    private fun applyTuningSnapshot(snap: TuningStateSnapshot) {
        serviceRunning = snap.serviceRunning
        speakerCorrectionAttached = snap.speakerCorrectionAttached
        mbcActive = snap.mbcActive
    }

    fun activateProfileSlot(slot: ProfileSlot) {
        viewModelScope.launch {
            val id = settings.getProfileSlotId(slot) ?: return@launch
            settings.setActiveProfileId(id)
            profileRevision++
            if (serviceRunning) {
                TuningForegroundService.reloadProfile(getApplication())
            }
            syncProfileMetadata(id, forceAdopt = true)
            refreshCharts()
        }
    }

    private suspend fun refreshProfileSlots() {
        migrateLegacyActiveProfileToSlot()
        val formatter = DateTimeFormatter.ofPattern("MMM d")
            .withZone(ZoneId.systemDefault())
        val states = ProfileSlot.entries.map { slot ->
            var id = settings.getProfileSlotId(slot)
            if (id != null && profiles.loadProfile(id) == null) {
                settings.clearProfileSlotId(slot)
                id = null
            }
            val loaded = id?.let { profiles.loadProfile(it) }
            val caption = loaded?.let { formatter.format(it.createdAt) }
            ProfileSlotUiState(
                slot = slot,
                profileId = id,
                caption = caption,
                profileTitle = loaded?.title,
            )
        }
        profileSlots = states
    }

    private suspend fun migrateLegacyActiveProfileToSlot() {
        val active = settings.activeProfileId.first() ?: return
        val profile = profiles.loadProfile(active) ?: return
        val slot = profile.layout.let { layout ->
            ProfileSlot.fromSpeakerLayout(layout)
        } ?: ProfileSlot.fromLayoutKey(
            JSONObject(profile.rawJson.orEmpty()).optString("speaker_layout", ""),
        ) ?: return
        if (settings.getProfileSlotId(slot) == null) {
            settings.setProfileSlotId(slot, active)
        }
    }

    private suspend fun assignProfileToSlot(profileId: String, layoutKey: String) {
        val slot = ProfileSlot.fromLayoutKey(layoutKey) ?: return
        val previous = settings.getProfileSlotId(slot)
        if (previous != null && previous != profileId) {
            profiles.deleteProfile(previous)
        }
        settings.setProfileSlotId(slot, profileId)
    }

    private suspend fun syncProfileMetadata(id: String?, forceAdopt: Boolean = false) {
        activeProfileTitle = id?.let { profiles.loadProfile(it)?.title }
        val raw = id?.let { profiles.loadProfile(it)?.rawJson }
        if (raw.isNullOrBlank()) {
            canRefit = false
            lastCheckVerdict = null
            profileSavedLoudnessMakeup = null
            if (id == null) {
                profileVoicing = tuning.voicing
            }
            optionsAdoptedFor = null
            return
        }
        val root = JSONObject(raw)
        profileSavedLoudnessMakeup = loudnessMakeupFromKey(root.optString("loudness", "protected"))
        lastCheckVerdict = root.optJSONObject("last_check")?.optString("verdict")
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

    fun saveMakeupToProfile() {
        val id = activeProfileId ?: return
        viewModelScope.launch {
            makeupSaveMessage = null
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val raw = profiles.loadProfile(id)?.rawJson ?: error("Profile missing")
                    val root = JSONObject(raw)
                    val key = tuning.loudnessMakeup.toUpstreamKey()
                    root.put("loudness", key)
                    profiles.updateProfile(id, root.toString()) ?: error("Could not save profile")
                }
            }
            result.onSuccess {
                profileSavedLoudnessMakeup = tuning.loudnessMakeup
                profileRevision++
                optionsAdoptedFor = optionsAdoptKey(id)
                makeupSaveMessage = "Makeup saved to this profile (${tuning.loudnessMakeup.name})."
                if (serviceRunning) {
                    TuningForegroundService.reloadProfile(getApplication())
                }
                refreshCharts()
            }.onFailure {
                makeupSaveMessage = it.message ?: "Could not save makeup to profile"
            }
        }
    }

    private suspend fun adoptOptionsFromProfile(root: JSONObject) {
        val bassFull = root.optString("bass", "normal") == "full"
        val loudness = loudnessMakeupFromKey(root.optString("loudness", "protected"))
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

    private fun loudnessMakeupFromKey(key: String): LoudnessMakeup = when (key) {
        "balanced" -> LoudnessMakeup.Balanced
        "matched" -> LoudnessMakeup.Matched
        else -> LoudnessMakeup.Protected
    }

    suspend fun loadActiveProfileRaw(): String? = withContext(Dispatchers.IO) {
        val id = activeProfileId ?: settings.activeProfileId.first()
        id?.let { profiles.loadProfile(it)?.rawJson }
    }

    private fun cancelPreviewAndChartJobs() {
        previewJob?.cancel()
        chartJob?.cancel()
        previewComputing = false
    }

    fun refreshCharts() {
        chartJob?.cancel()
        chartJob = viewModelScope.launch {
            try {
                refreshChartsNow()
            } catch (_: CancellationException) {
                // Superseded by a newer refresh or refit.
            }
        }
    }

    private suspend fun refreshChartsNow() {
        chartError = null
        val raw = loadActiveProfileRaw()
        if (raw.isNullOrBlank()) {
            chartData = null
            return
        }
        val voicingPreviewPending = refitPending && refitState !is RefitState.Running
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
                var previewCombined: FloatArray? = null
                var voicingPreview: VoicingPreviewCurves? = null
                if (voicingPreviewPending) {
                    val preview = runCatching {
                        CalibrationBridge.previewVoicingCharts(
                            raw,
                            tuning.voicing.toUpstreamKey(),
                        )
                    }.getOrNull()
                    if (preview != null) {
                        previewCombined =
                            preview.optJSONArray("equalizer_combined_db")?.toFloatArray()
                        val correction =
                            preview.optJSONArray("correction_response_db")?.toFloatArray()
                        val predicted =
                            preview.optJSONArray("predicted_response_db")?.toFloatArray()
                        if (correction != null) {
                            voicingPreview = VoicingPreviewCurves(
                                correctionDb = correction,
                                predictedDb = predicted,
                            )
                        }
                    }
                }
                val eqJson = CalibrationBridge.equalizerChartJson(raw, bass, loudness)
                val equalizer = ProfileChartDataParser.parseEqualizer(eqJson, previewCombined)
                base.copy(equalizer = equalizer, voicingPreview = voicingPreview)
            }.getOrNull()
        }
        if (loaded == null) {
            chartError = "Could not read chart data."
            chartData = null
            return
        }
        chartData = loaded
    }

    private fun org.json.JSONArray.toFloatArray(): FloatArray {
        return FloatArray(length()) { getDouble(it).toFloat() }
    }

    fun scheduleVoicingPreview() {
        if (refitState is RefitState.Running) return
        previewJob?.cancel()
        if (!refitPending) {
            previewComputing = false
            refreshCharts()
            return
        }
        previewComputing = true
        previewJob = viewModelScope.launch {
            try {
                delay(VOICING_PREVIEW_DEBOUNCE_MS)
                if (refitState is RefitState.Running) return@launch
                refreshCharts()
            } catch (_: CancellationException) {
            } finally {
                previewComputing = false
            }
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

    fun onAcknowledgeProcessedMicRisk(ack: Boolean) {
        acknowledgeProcessedMicRisk = ack
    }

    fun updateTuning(block: PlaybackTuning.() -> PlaybackTuning) {
        val previous = tuning
        tuning = tuning.block()
        if (previous.loudnessMakeup != tuning.loudnessMakeup) {
            makeupSaveMessage = null
        }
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
        if (!running) {
            speakerCorrectionAttached = false
            mbcActive = false
        }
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
        refitJob?.cancel()
        cancelPreviewAndChartJobs()
        val targetVoicing = tuning.voicing
        val voicingKey = targetVoicing.toUpstreamKey()
        val bassKey = CalibrationBridge.bassKey(tuning.fullerBass)
        val loudnessKey = tuning.loudnessMakeup.toUpstreamKey()
        refitJob = viewModelScope.launch {
            refitState = RefitState.Running
            refreshCharts()
            try {
                val result = withContext(Dispatchers.IO) {
                    withTimeout(REFIT_TIMEOUT_MS) {
                        runCatching {
                            CalibrationBridge.init(getApplication())
                            val raw = profiles.loadProfile(id)?.rawJson ?: error("Profile missing")
                            val refitted = CalibrationBridge.refitProfile(
                                raw,
                                voicingKey,
                                bassKey,
                                loudnessKey,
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
                        }
                    }
                }
                result.onSuccess {
                    profileVoicing = targetVoicing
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
            } catch (_: TimeoutCancellationException) {
                refitState = RefitState.Failed(
                    "Refit timed out. Keep the app open and try again.",
                )
            } catch (e: CancellationException) {
                refitState = RefitState.Idle
                throw e
            }
        }
    }

    fun calibrate() {
        if (!layoutReady) {
            calibrationState = CalibrationState.Failed("Select single or dual speakers.")
            return
        }
        if (!unprocessedMicSupported && !acknowledgeProcessedMicRisk) {
            calibrationState = CalibrationState.Failed(
                "Acknowledge the microphone warning before calibrating.",
            )
            return
        }
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            calibrationState = CalibrationState.Running("Starting…")
            try {
                if (!serviceRunning) {
                    startService()
                }
                TuningForegroundService.setCalibratingAndWait(ctx, true)
                val manual = if (layout == SpeakerLayout.Auto) autoManualPick else null
                val profileId = calibrationSession.run(
                    layout,
                    manual,
                    tuning,
                    onState = { state -> calibrationState = state },
                    allowNonUnprocessedMic = acknowledgeProcessedMicRisk || unprocessedMicSupported,
                )
                if (profileId != null) {
                    val layoutKey = profiles.loadProfile(profileId)?.rawJson?.let { raw ->
                        JSONObject(raw).optString("speaker_layout", "stereo_lr")
                    } ?: "stereo_lr"
                    assignProfileToSlot(profileId, layoutKey)
                    settings.setActiveProfileId(profileId)
                    TuningForegroundService.reloadProfile(ctx)
                    profileRevision++
                    syncProfileMetadata(profileId, forceAdopt = true)
                    refreshCharts()
                    refreshProfileSlots()
                }
            } finally {
                runCatching { TuningForegroundService.setCalibratingAndWait(ctx, false) }
            }
        }
    }

    fun checkCalibration() {
        val id = activeProfileId ?: run {
            checkStatus = "No active profile."
            return
        }
        viewModelScope.launch {
            checkRunning = true
            checkStatus = null
            checkStatusSubtext = null
            val ctx = getApplication<Application>()
            if (serviceRunning) {
                TuningForegroundService.setCalibratingAndWait(ctx, true)
            } else {
                TuningForegroundService.setCalibrating(ctx, true)
            }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    CalibrationBridge.init(ctx)
                    val raw = profiles.loadProfile(id)?.rawJson ?: error("Profile missing")
                    val root = JSONObject(raw)
                    val layoutKey = root.optString("speaker_layout", "stereo_lr")
                    val level = root.optJSONObject("measurement")
                        ?.optJSONObject("level_search")
                        ?.optDouble("selected_level_dbfs")
                        ?: root.optJSONObject("measurement")
                            ?.optDouble("level_dbfs")
                        ?: -20.0
                    val report = calibrationSession.runCheck(
                        raw,
                        layoutKey,
                        level,
                        { },
                    ) ?: error("Check failed")
                    val updated = root.apply { put("last_check", report) }
                    profiles.updateProfile(id, updated.toString())
                    report
                }
            }
            if (serviceRunning) {
                TuningForegroundService.setCalibratingAndWait(ctx, false)
            } else {
                TuningForegroundService.setCalibrating(ctx, false)
            }
            checkRunning = false
            result.onSuccess { report ->
                lastCheckVerdict = report.optString("verdict")
                val formatted = CalibrationCheckSummary.format(report)
                checkStatus = formatted.headline
                checkStatusSubtext = formatted.subtext
                profileRevision++
            }.onFailure {
                checkStatus = it.message ?: "Check failed"
                checkStatusSubtext = null
            }
        }
    }

    fun improveFromLastCheck() {
        val id = activeProfileId ?: return
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    CalibrationBridge.init(getApplication())
                    val raw = profiles.loadProfile(id)?.rawJson ?: error("Profile missing")
                    val root = JSONObject(raw)
                    val check = root.optJSONObject("last_check") ?: error("Run check first")
                    val improved = CalibrationBridge.improveProfileFromCheck(raw, check.toString())
                    profiles.updateProfile(id, improved) ?: error("Save failed")
                    improved
                }
            }
            result.onSuccess {
                profileRevision++
                if (serviceRunning) {
                    TuningForegroundService.reloadProfile(getApplication())
                }
                checkStatus = "Profile refined from check."
                checkStatusSubtext = null
                refreshCharts()
            }.onFailure {
                checkStatus = it.message ?: "Improve failed"
                checkStatusSubtext = null
            }
        }
    }
}