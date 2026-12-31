package com.tfs.speakercalib.ui.chart

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Composable
fun CorrectionChart(
    data: ProfileChartData,
    calibrationEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val correction = data.correctionDb ?: return
    val preview = data.voicingPreview
    val axis = remember { LogAxis(40f, 20_000f, -21f, 9f) }
    val padding = remember { PlotPadding() }
    val (freq, series) = remember(data) {
        downsample(data.frequenciesHz, correction)
    }
    val curve = series.firstOrNull() ?: return
    val previewCurve = preview?.correctionDb?.takeIf { it.size == correction.size }?.let {
        downsample(data.frequenciesHz, it).second.firstOrNull()
    }
    val colors = MaterialTheme.colorScheme
    val alpha = if (calibrationEnabled) 1f else 0.35f
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(140.dp),
    ) {
        drawLogGrid(axis, padding, colors.onSurfaceVariant)
        val plotLeft = padding.left
        val plotTop = padding.top
        val plotWidth = size.width - padding.left - padding.right
        val zeroY = axis.yFor(0f, plotTop, size.height - padding.top - padding.bottom)
        drawLine(
            Color.White.copy(alpha = 0.5f * alpha),
            androidx.compose.ui.geometry.Offset(plotLeft, zeroY),
            androidx.compose.ui.geometry.Offset(plotLeft + plotWidth, zeroY),
            strokeWidth = 1.5f,
        )
        drawSeries(
            freq,
            curve,
            axis,
            padding,
            colors.primary,
            strokeWidth = 2.2f,
            alpha = alpha,
        )
        previewCurve?.let { previewValues ->
            drawSeries(
                freq,
                previewValues,
                axis,
                padding,
                colors.tertiary,
                strokeWidth = 2f,
                dashed = true,
                alpha = alpha * 0.9f,
            )
        }
    }
}