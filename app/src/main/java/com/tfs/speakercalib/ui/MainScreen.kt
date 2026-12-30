package com.tfs.speakercalib.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tfs.speakercalib.audio.ResolvedSpeakerLayout
import com.tfs.speakercalib.calibration.CalibrationState
import com.tfs.speakercalib.model.LoudnessMakeup
import com.tfs.speakercalib.model.PlaybackTuning
import com.tfs.speakercalib.model.SpeakerLayout
import com.tfs.speakercalib.model.Voicing

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    viewModel: MainViewModel = viewModel(),
    onViewProfile: () -> Unit = {},
) {
    val context = LocalContext.current
    val permissions = buildList {
        add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { }

    LaunchedEffect(Unit) {
        permissionLauncher.launch(permissions.toTypedArray())
        viewModel.checkPython()
    }

    LaunchedEffect(viewModel.tuning.calibrationEnabled, viewModel.serviceRunning) {
        if (viewModel.serviceRunning) {
            com.tfs.speakercalib.audio.TuningForegroundService.setCalibrationEnabled(
                context,
                viewModel.tuning.calibrationEnabled,
            )
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("TFS Speaker Calibrator", style = MaterialTheme.typography.headlineSmall)
        Text(viewModel.pythonStatus, style = MaterialTheme.typography.bodySmall)
        viewModel.activeProfileTitle?.let { title ->
            Text("Active profile: $title", style = MaterialTheme.typography.bodySmall)
        }

        OutlinedButton(
            onClick = onViewProfile,
            enabled = viewModel.activeProfileId != null,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("View profile")
        }

        LayoutPicker(
            layout = viewModel.layout,
            onSelected = viewModel::onLayoutSelected,
        )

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

        Text("Main switches (upstream parity)", style = MaterialTheme.typography.titleMedium)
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

        VoicingPicker(
            voicing = viewModel.tuning.voicing,
            onSelected = { value ->
                viewModel.updateTuning { copy(voicing = value) }
            },
        )

        val calibrating = viewModel.calibrationState is CalibrationState.Running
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
    }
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