package com.tfs.speakercalib.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.tfs.speakercalib.ui.chart.ChartLegendMeasured
import com.tfs.speakercalib.ui.chart.CollapsibleChartHelp
import com.tfs.speakercalib.ui.chart.DeepBassEqualizerStrip
import com.tfs.speakercalib.ui.chart.EqualizerChart
import com.tfs.speakercalib.ui.chart.MeasuredResponseChart
import com.tfs.speakercalib.ui.chart.ProfileChartData
import com.tfs.speakercalib.dsp.CalibrationBridge
import com.tfs.speakercalib.ui.chart.ProfileChartDataParser
import org.json.JSONObject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileDetailsScreen(
    viewModel: MainViewModel,
    onBack: () -> Unit,
) {
    var chartData by remember { mutableStateOf<ProfileChartData?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var lastCheckSummary by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(
        viewModel.tuning.fullerBass,
        viewModel.tuning.loudnessMakeup,
        viewModel.profileRevision,
    ) {
        val raw = viewModel.loadActiveProfileRaw()
        if (raw.isNullOrBlank()) {
            loadError = "Calibrate speakers first."
        } else {
            CalibrationBridge.init(viewModel.getApplication())
            val bass = CalibrationBridge.bassKey(viewModel.tuning.fullerBass)
            val loudness = viewModel.tuning.loudnessMakeup.toUpstreamKey()
            val variantJson = CalibrationBridge.chartSeriesForVariant(raw, bass, loudness)
            val base = ProfileChartDataParser.parseFromVariantJson(variantJson)
                ?: ProfileChartDataParser.parse(CalibrationBridge.repairChartSeries(raw))
            val eqJson = CalibrationBridge.equalizerChartJson(raw, bass, loudness)
            val equalizer = ProfileChartDataParser.parseEqualizer(eqJson)
            chartData = base?.copy(equalizer = equalizer)
            lastCheckSummary = JSONObject(raw).optJSONObject("last_check")?.let { check ->
                CalibrationCheckSummary.format(check).let { formatted ->
                    listOfNotNull(formatted.headline, formatted.subtext).joinToString("\n")
                }
            }
            if (chartData == null) {
                loadError = "Could not read chart data from this profile."
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(chartData?.title ?: "Profile") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 20.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when {
                loadError != null -> Text(loadError!!, color = MaterialTheme.colorScheme.error)
                chartData == null -> Text("Loading…", style = MaterialTheme.typography.bodySmall)
                else -> {
                    val data = chartData!!
                    lastCheckSummary?.let { summary ->
                        Text("Last check", style = MaterialTheme.typography.titleSmall)
                        Text(summary, style = MaterialTheme.typography.bodySmall)
                    }
                    if (!viewModel.tuning.calibrationEnabled) {
                        Text(
                            "Calibration is off — charts show the stored profile; audio is " +
                                "level-matched flat bypass.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (data.hasMeasuredChart()) {
                        Text(
                            "Measured response",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        MeasuredResponseChart(data = data)
                        CollapsibleChartHelp {
                            ChartLegendMeasured()
                        }
                    }
                    if (data.hasEqualizerChart()) {
                        Text(
                            "Equalizer — what the calibration does",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        EqualizerChart(
                            data = data.equalizer!!,
                            calibrationEnabled = viewModel.tuning.calibrationEnabled,
                        )
                        DeepBassEqualizerStrip(
                            deepBassEnabled = viewModel.tuning.deepBass,
                            cornerHz = data.deepBassCornerHz,
                        )
                    }
                    if (!data.hasMeasuredChart() && !data.hasEqualizerChart()) {
                        Text("This profile has no drawable frequency data.")
                    }
                }
            }
        }
    }
}
