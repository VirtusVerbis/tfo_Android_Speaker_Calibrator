package com.tfs.speakercalib.ui

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tfs.speakercalib.audio.ResolvedSpeakerLayout
import com.tfs.speakercalib.calibration.CalibrationState
import com.tfs.speakercalib.model.LoudnessMakeup
import com.tfs.speakercalib.model.ProfileSlot
import com.tfs.speakercalib.model.SpeakerLayout
import com.tfs.speakercalib.model.Voicing
import com.tfs.speakercalib.ui.chart.ChartLegendEqualizer
import com.tfs.speakercalib.ui.chart.ChartLegendMeasured
import com.tfs.speakercalib.ui.chart.CollapsibleChartHelp
import com.tfs.speakercalib.ui.chart.DeepBassEqualizerStrip
import com.tfs.speakercalib.ui.chart.EqualizerChart
import com.tfs.speakercalib.ui.chart.GraphicEqualizerPanel
import com.tfs.speakercalib.ui.chart.MeasuredResponseChart
import com.tfs.speakercalib.ui.chart.SpectrumBandMapper
import com.tfs.speakercalib.ui.chart.SpectrumBands
import com.tfs.speakercalib.ui.chart.SpectrumCapture
import com.tfs.speakercalib.ui.chart.SpectrumDisplayConfig

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    viewModel: MainViewModel = viewModel(),
    onDiagnostics: () -> Unit = {},
) {
    val permissions = buildList {
        add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    var activityResumed by remember {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    var spectrumBands by remember { mutableStateOf(FloatArray(SpectrumBands.BAND_COUNT)) }
    var spectrumPeaks by remember { mutableStateOf(FloatArray(SpectrumBands.BAND_COUNT)) }
    val spectrumCapture = remember {
        SpectrumCapture { bands ->
            mainHandler.post {
                spectrumBands = bands
                spectrumPeaks = SpectrumBandMapper.updatePeaks(
                    spectrumPeaks,
                    bands,
                    decay = SpectrumDisplayConfig.PEAK_HOLD_DECAY_PER_FRAME,
                )
            }
        }
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        if (grants[Manifest.permission.RECORD_AUDIO] == true && activityResumed &&
            viewModel.calibrationState !is CalibrationState.Running &&
            !viewModel.checkRunning
        ) {
            spectrumCapture.release()
            spectrumCapture.start()
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> activityResumed = true
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> activityResumed = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(Unit) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action == "android.media.VOLUME_CHANGED_ACTION") {
                    viewModel.refreshGraphicEq()
                }
            }
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter("android.media.VOLUME_CHANGED_ACTION"),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }

    val measuring = viewModel.calibrationState is CalibrationState.Running || viewModel.checkRunning
    LaunchedEffect(activityResumed, measuring) {
        if (activityResumed && !measuring) {
            spectrumCapture.start()
        } else {
            spectrumCapture.release()
            spectrumPeaks = FloatArray(SpectrumBands.BAND_COUNT)
        }
    }

    LaunchedEffect(viewModel.spectrumScale) {
        spectrumCapture.setScale(viewModel.spectrumScale)
        spectrumPeaks = FloatArray(SpectrumBands.BAND_COUNT)
        spectrumBands = FloatArray(SpectrumBands.BAND_COUNT)
    }

    DisposableEffect(spectrumCapture) {
        onDispose { spectrumCapture.release() }
    }

    LaunchedEffect(Unit) {
        permissionLauncher.launch(permissions.toTypedArray())
        viewModel.checkPython()
        viewModel.refreshTuningStateFromSystem()
        viewModel.refreshGraphicEq()
    }

    LaunchedEffect(
        viewModel.activeProfileId,
        viewModel.profileRevision,
        viewModel.tuning.fullerBass,
        viewModel.tuning.deepBass,
        viewModel.tuning.loudnessCompensation,
        viewModel.tuning.loudnessMakeup,
        viewModel.tuning.calibrationEnabled,
        viewModel.tuning.voicing,
        viewModel.profileVoicing,
        viewModel.serviceRunning,
        viewModel.mbcActive,
    ) {
        viewModel.refreshCharts()
        viewModel.refreshGraphicEq()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("tfo Speaker Calibrator", style = MaterialTheme.typography.headlineSmall)
        Text(viewModel.pythonStatus, style = MaterialTheme.typography.bodySmall)
        viewModel.activeProfileTitle?.let { title ->
            Text("Active profile: $title", style = MaterialTheme.typography.bodySmall)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { viewModel.startService() },
                enabled = !viewModel.serviceRunning,
            ) {
                Text("Start tuning service")
            }
            OutlinedButton(
                onClick = { viewModel.stopService() },
                enabled = viewModel.serviceRunning,
            ) {
                Text("Stop")
            }
        }

        GraphicEqualizerPanel(
            snapshot = viewModel.graphicEq,
            spectrumBands = spectrumBands,
            spectrumPeaks = spectrumPeaks,
            graphicEqOverlayEnabled = viewModel.graphicEqOverlayEnabled,
            onGraphicEqOverlayEnabled = viewModel::updateGraphicEqOverlayEnabled,
            spectrumScale = viewModel.spectrumScale,
            onSpectrumScale = viewModel::updateSpectrumScale,
            spectrumRainbowEnabled = viewModel.spectrumRainbowEnabled,
            onSpectrumRainbowEnabled = viewModel::updateSpectrumRainbowEnabled,
            rainbowAnimating = viewModel.spectrumRainbowEnabled && activityResumed,
        )

        Text("Frequency response", style = MaterialTheme.typography.titleMedium)
        when {
            viewModel.chartError != null -> {
                Text(viewModel.chartError!!, color = MaterialTheme.colorScheme.error)
            }
            viewModel.chartData == null -> {
                Text(
                    "Calibrate speakers to see measured response and correction curves.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            else -> {
                val data = viewModel.chartData!!
                if (!viewModel.tuning.calibrationEnabled) {
                    Text(
                        "Calibration off — curves show the profile; audio is level-matched bypass.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (viewModel.refitPending) {
                    Text(
                        if (viewModel.previewComputing) {
                            "Computing voicing preview…"
                        } else {
                            "Preview only (dashed) — not playing until you tap Refit."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
                if (data.hasMeasuredChart()) {
                    Text("Measured response", style = MaterialTheme.typography.bodyMedium)
                    MeasuredResponseChart(data = data)
                    CollapsibleChartHelp {
                        ChartLegendMeasured()
                    }
                }
                if (data.hasEqualizerChart()) {
                    val eqTitle = buildString {
                        append("Equalizer — what the calibration does")
                        if (!viewModel.tuning.calibrationEnabled) append(" (switched off)")
                    }
                    Text(eqTitle, style = MaterialTheme.typography.bodyMedium)
                    EqualizerChart(
                        data = data.equalizer!!,
                        calibrationEnabled = viewModel.tuning.calibrationEnabled,
                    )
                    CollapsibleChartHelp {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "Coloured bands are individual filters; solid line is the designed sum.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            ChartLegendEqualizer()
                            DeepBassEqualizerStrip(
                                deepBassEnabled = viewModel.tuning.deepBass,
                                cornerHz = data.deepBassCornerHz,
                            )
                            if (viewModel.tuning.loudnessCompensation) {
                                Text(
                                    "Loudness on — chart shows nominal PEQ; contour follows media volume.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }

        SoundProfileCollapsibleSection(viewModel)

        val calibrating = viewModel.calibrationState is CalibrationState.Running

        PlayingCalibrationSlots(
            slots = viewModel.profileSlots,
            activeProfileId = viewModel.activeProfileId,
            onSelectSlot = viewModel::activateProfileSlot,
        )

        Text("Calibrate speakers", style = MaterialTheme.typography.titleMedium)
        LayoutPicker(
            layout = viewModel.layout,
            onSelected = viewModel::onLayoutSelected,
        )
        if (viewModel.layout == SpeakerLayout.StereoHybrid) {
            Text(
                "Use when stereo is bottom speaker + earpiece, not two matched drivers.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (!viewModel.unprocessedMicSupported) {
            Text(
                "Microphone may not be unprocessed on this device; vendor DSP can color measurements.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            ToggleRow(
                label = "Calibrate anyway",
                checked = viewModel.acknowledgeProcessedMicRisk,
                onChecked = viewModel::onAcknowledgeProcessedMicRisk,
            )
        }
        if (viewModel.layout == SpeakerLayout.Auto &&
            viewModel.autoResolved == ResolvedSpeakerLayout.Unresolved
        ) {
            Text(
                "Auto could not detect speaker layout. Choose one:",
                style = MaterialTheme.typography.bodyMedium,
            )
            SpeakerLayoutToggle(
                selected = viewModel.autoManualPick,
                onSelected = viewModel::onAutoManualPick,
            )
        }
        Text(
            "Set media volume to your usual listening level (about mid–high). Avoid near-zero " +
                "and maximum if the speaker distorts. Keep volume unchanged for the whole run.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            "Louder (makeup) under Sound profile is stored in the new profile—set it before " +
                "calibrating, or save it to an existing profile after.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(
            onClick = { viewModel.calibrate() },
            enabled = viewModel.layoutReady && !calibrating,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (calibrating) "Calibrating…" else "Calibrate speakers")
        }
        when (val state = viewModel.calibrationState) {
            is CalibrationState.Running -> Text(state.message, style = MaterialTheme.typography.bodySmall)
            is CalibrationState.Failed -> Text(state.message, color = MaterialTheme.colorScheme.error)
            is CalibrationState.Succeeded -> Text(
                "Saved profile: ${state.title}",
                style = MaterialTheme.typography.bodySmall,
            )
            CalibrationState.Idle -> Unit
        }
        if (viewModel.activeProfileId != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { viewModel.checkCalibration() },
                    enabled = !viewModel.checkRunning && !calibrating,
                ) {
                    Text(if (viewModel.checkRunning) "Checking…" else "Check calibration")
                }
                OutlinedButton(
                    onClick = { viewModel.improveFromLastCheck() },
                    enabled = viewModel.canImproveFromCheck &&
                        !viewModel.checkRunning && !calibrating,
                ) {
                    Text("Improve from check")
                }
            }
            viewModel.checkStatus?.let { status ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(status, style = MaterialTheme.typography.bodySmall)
                    viewModel.checkStatusSubtext?.let { sub ->
                        Text(
                            sub,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        OutlinedButton(onClick = onDiagnostics, modifier = Modifier.fillMaxWidth()) {
            Text("Diagnostics")
        }
    }
}

@Composable
private fun SoundProfileCollapsibleSection(viewModel: MainViewModel) {
    var expanded by remember { mutableStateOf(false) }
    val refitting = viewModel.refitState is MainViewModel.RefitState.Running
    val calibrating = viewModel.calibrationState is CalibrationState.Running

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded },
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Sound profile", style = MaterialTheme.typography.titleMedium)
            Icon(
                imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = if (expanded) "Collapse" else "Expand",
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(),
            exit = shrinkVertically(),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ToggleRow("Calibration", viewModel.tuning.calibrationEnabled) {
                    viewModel.updateTuning { copy(calibrationEnabled = it) }
                }
                ToggleRow("Fuller bass", viewModel.tuning.fullerBass) {
                    viewModel.updateTuning { copy(fullerBass = it) }
                }
                ToggleRow("Deep bass", viewModel.tuning.deepBass) {
                    viewModel.updateTuning { copy(deepBass = it) }
                }
                ToggleRow("Loudness", viewModel.tuning.loudnessCompensation) {
                    viewModel.updateTuning { copy(loudnessCompensation = it) }
                }
                MakeupPicker(
                    makeup = viewModel.tuning.loudnessMakeup,
                    onSelected = { mode ->
                        viewModel.updateTuning { copy(loudnessMakeup = mode) }
                    },
                )
                if (viewModel.activeProfileId != null) {
                    if (viewModel.makeupDirtyForProfile) {
                        OutlinedButton(
                            onClick = { viewModel.saveMakeupToProfile() },
                            enabled = !refitting && !calibrating,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Save makeup to profile")
                        }
                    } else {
                        Text(
                            "Makeup matches saved profile",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                viewModel.makeupSaveMessage?.let { msg ->
                    Text(
                        msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (msg.startsWith("Makeup saved")) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                    )
                }
                Text(
                    "Live adjustment uses the picker; save writes Louder (makeup) into this " +
                        "profile so slot changes and restarts keep your choice. No new sweeps.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Text("Tune voicing", style = MaterialTheme.typography.titleMedium)
                VoicingPicker(
                    voicing = viewModel.tuning.voicing,
                    onSelected = { viewModel.updateVoicingOnly(it) },
                )
                Text(
                    "Shapes the EQ target. Not instant like the switches above—tap Refit after " +
                        "changing, or set before Calibrate.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(
                    onClick = { viewModel.refitVoicing() },
                    enabled = viewModel.refitPending && !refitting && !calibrating,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (refitting) "Refitting…" else "Refit with these settings")
                }
                Text(
                    "Re-fits your last measurement. No new sweeps.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (refitting) {
                    Text(
                        "Fitting voicing — usually under a minute. Chart preview is paused until this finishes.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                when (val refit = viewModel.refitState) {
                    is MainViewModel.RefitState.Failed -> Text(
                        refit.message,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    else -> Unit
                }
                if (!viewModel.canRefit && viewModel.activeProfileId != null) {
                    Text(
                        "Voicing changes apply on the next calibration.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlayingCalibrationSlots(
    slots: List<com.tfs.speakercalib.model.ProfileSlotUiState>,
    activeProfileId: String?,
    onSelectSlot: (ProfileSlot) -> Unit,
) {
    if (slots.isEmpty()) return
    Text("Playing calibration", style = MaterialTheme.typography.titleMedium)
    Text(
        "Switch saved layouts without re-measuring. Calibrate below replaces that slot.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    SingleChoiceSegmentedButtonRow(
        modifier = Modifier
            .fillMaxWidth()
            .selectableGroup(),
    ) {
        slots.forEachIndexed { index, state ->
            val hasProfile = state.profileId != null
            val selected = hasProfile && state.profileId == activeProfileId
            SegmentedButton(
                shape = SegmentedButtonDefaults.itemShape(index, slots.size),
                onClick = { onSelectSlot(state.slot) },
                enabled = hasProfile,
                selected = selected,
                icon = {},
            ) {
                Text(state.slot.segmentLabel)
            }
        }
    }
    val activeSlot = slots.find { it.profileId != null && it.profileId == activeProfileId }
    val hint = when {
        activeSlot != null && activeSlot.caption != null -> {
            buildList {
                add("${activeSlot.slot.segmentLabel} · saved ${activeSlot.caption}")
                activeSlot.profileTitle?.takeIf { it.isNotBlank() }?.let { add(it) }
            }.joinToString(" · ")
        }
        slots.none { it.profileId != null } ->
            "No calibrations saved yet."
        else ->
            "Tap a segment to apply that layout's profile."
    }
    Text(
        hint,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SpeakerLayoutToggle(
    selected: ResolvedSpeakerLayout?,
    onSelected: (ResolvedSpeakerLayout) -> Unit,
) {
    val options = listOf(
        ResolvedSpeakerLayout.Mono to "Single",
        ResolvedSpeakerLayout.StereoLr to "Dual",
    )
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth().selectableGroup()) {
        options.forEachIndexed { index, (value, label) ->
            SegmentedButton(
                shape = SegmentedButtonDefaults.itemShape(index, options.size),
                onClick = { onSelected(value) },
                selected = selected == value,
            ) {
                Text(label)
            }
        }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label)
        Switch(checked = checked, onCheckedChange = onChecked)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LayoutPicker(layout: SpeakerLayout, onSelected: (SpeakerLayout) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val mvpOptions = listOf(
        SpeakerLayout.Auto,
        SpeakerLayout.Mono,
        SpeakerLayout.StereoLr,
        SpeakerLayout.StereoHybrid,
    )
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        TextField(
            value = layout.displayName,
            onValueChange = {},
            readOnly = true,
            label = { Text("Speaker layout") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier
                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                .fillMaxWidth(),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            mvpOptions.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.displayName) },
                    onClick = {
                        onSelected(option)
                        expanded = false
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MakeupPicker(makeup: LoudnessMakeup, onSelected: (LoudnessMakeup) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        TextField(
            value = makeup.name,
            onValueChange = {},
            readOnly = true,
            label = { Text("Louder (makeup)") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier
                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                .fillMaxWidth(),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            LoudnessMakeup.entries.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.name) },
                    onClick = {
                        onSelected(option)
                        expanded = false
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VoicingPicker(voicing: Voicing, onSelected: (Voicing) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        TextField(
            value = voicing.name,
            onValueChange = {},
            readOnly = true,
            label = { Text("Voicing") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier
                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                .fillMaxWidth(),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            Voicing.entries.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.name) },
                    onClick = {
                        onSelected(option)
                        expanded = false
                    },
                )
            }
        }
    }
}