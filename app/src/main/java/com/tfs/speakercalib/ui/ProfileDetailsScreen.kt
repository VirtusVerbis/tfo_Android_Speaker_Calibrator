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
import com.tfs.speakercalib.ui.chart.CorrectionChart
import com.tfs.speakercalib.ui.chart.MeasuredResponseChart
import com.tfs.speakercalib.ui.chart.ProfileChartData
import com.tfs.speakercalib.dsp.CalibrationBridge
import com.tfs.speakercalib.ui.chart.ProfileChartDataParser

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileDetailsScreen(
    viewModel: MainViewModel,
    onBack: () -> Unit,
) {
    var chartData by remember { mutableStateOf<ProfileChartData?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        val raw = viewModel.loadActiveProfileRaw()
        if (raw.isNullOrBlank()) {
            loadError = "Calibrate speakers first."
        } else {
            CalibrationBridge.init(viewModel.getApplication())
            chartData = ProfileChartDataParser.parse(raw)
                ?: ProfileChartDataParser.parse(
                    CalibrationBridge.repairChartSeries(raw),
                )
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
                        ChartLegendMeasured()
                    }
                    if (data.hasCorrectionChart()) {
                        Text(
                            "EQ correction vs flat (0 dB)",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        CorrectionChart(
                            data = data,
                            calibrationEnabled = viewModel.tuning.calibrationEnabled,
                        )
                        ChartLegendCorrection()
                    }
                    if (!data.hasMeasuredChart() && !data.hasCorrectionChart()) {
                        Text("This profile has no drawable frequency data.")
                    }
                }
            }
        }
    }
}

@Composable
private fun ChartLegendMeasured() {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Solid: measured L (bright) / R (dim), ±12 dB vs 250–1 kHz median", style = MaterialTheme.typography.bodySmall)
        Text("Shaded: repeat / noise uncertainty", style = MaterialTheme.typography.bodySmall)
        Text("Dashed accent: predicted after correction · Dotted: target curve", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ChartLegendCorrection() {
    Text(
        "0 dB is flat (no EQ). The line is the correction the profile applies before the limiter.",
        style = MaterialTheme.typography.bodySmall,
    )
}