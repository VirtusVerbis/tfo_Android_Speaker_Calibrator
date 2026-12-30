package com.tfs.speakercalib.ui

import android.app.Application
import androidx.compose.runtime.getValue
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
import com.tfs.speakercalib.model.PlaybackTuning
import com.tfs.speakercalib.model.SpeakerLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

    init {
        settings.speakerLayout
            .onEach { layout = it }
            .launchIn(viewModelScope)
        settings.activeProfileId
            .onEach { id ->
                activeProfileId = id
                viewModelScope.launch {
                    activeProfileTitle = id?.let { profiles.loadProfile(it)?.title }
                }
            }
            .launchIn(viewModelScope)
    }

    suspend fun loadActiveProfileRaw(): String? = withContext(Dispatchers.IO) {
        val id = activeProfileId ?: settings.activeProfileId.first()
        id?.let { profiles.loadProfile(it)?.rawJson }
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
        if (serviceRunning) {
            val ctx = getApplication<Application>()
            TuningForegroundService.setCalibrationEnabled(ctx, tuning.calibrationEnabled)
            TuningForegroundService.reloadProfile(ctx)
        }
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
        TuningForegroundService.reloadProfile(ctx)
        serviceRunning = true
    }

    fun stopService() {
        TuningForegroundService.stop(getApplication())
        serviceRunning = false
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
                activeProfileTitle = profiles.loadProfile(profileId)?.title
            }
        }
    }
}