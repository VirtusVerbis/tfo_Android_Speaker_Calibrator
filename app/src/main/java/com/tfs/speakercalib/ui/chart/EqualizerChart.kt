package com.tfs.speakercalib.ui.chart

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp

@Composable
fun EqualizerChart(
    data: EqualizerChartData,
    calibrationEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    if (!data.hasContent()) return
    val axis = remember { LogAxis(40f, 20_000f, -21f, 9f) }
    val padding = remember { PlotPadding(left = 40f) }
    val colors = MaterialTheme.colorScheme
    val alpha = if (calibrationEnabled) 1f else 0.35f
    val nodeSections = remember(data) {
        data.sections.filter { it.node }
    }
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(180.dp),
    ) {
        drawLogGrid(
            axis = axis,
            padding = padding,
            gridColor = colors.onSurfaceVariant,
            dbStep = 3f,
            labeledDbStep = 6f,
            frequencyTicksHz = listOf(50f, 100f, 200f, 500f, 1000f, 2000f, 5000f, 10_000f, 20_000f),
            frequencyLabels = listOf("50", "100", "200", "500", "1k", "2k", "5k", "10k", "20k"),
        )
        val plotLeft = padding.left
        val plotTop = padding.top
        val plotWidth = size.width - padding.left - padding.right
        val plotHeight = size.height - padding.top - padding.bottom
        val zeroY = axis.yFor(0f, plotTop, plotHeight)

        data.sections.forEachIndexed { index, section ->
            val bandIndex = nodeSections.indexOf(section).coerceAtLeast(0)
            val color = if (section.node) {
                bandColor(bandIndex)
            } else {
                colors.onSurfaceVariant
            }
            val fillAlpha = if (section.node) 0.16f else 0.08f
            val strokeAlpha = if (section.node) 0.7f else 0.35f
            val fillPath = Path()
            fillPath.moveTo(axis.xFor(data.frequenciesHz.first(), plotLeft, plotWidth), zeroY)
            section.curveDb.forEachIndexed { i, db ->
                val hz = data.frequenciesHz.getOrNull(i) ?: return@forEachIndexed
                fillPath.lineTo(axis.xFor(hz, plotLeft, plotWidth), axis.yFor(db, plotTop, plotHeight))
            }
            fillPath.lineTo(
                axis.xFor(data.frequenciesHz.last(), plotLeft, plotWidth),
                zeroY,
            )
            fillPath.close()
            drawPath(fillPath, color.copy(alpha = fillAlpha * alpha))
            drawSeries(
                data.frequenciesHz,
                section.curveDb,
                axis,
                padding,
                color,
                strokeWidth = 1.1f,
                alpha = strokeAlpha * alpha,
            )
        }

        drawSeries(
            data.frequenciesHz,
            data.combinedDb,
            axis,
            padding,
            colors.onSurface,
            strokeWidth = 2.2f,
            alpha = 0.95f * alpha,
        )
        data.combinedAppliedDb?.let { applied ->
            drawSeries(
                data.frequenciesHz,
                applied,
                axis,
                padding,
                colors.tertiary,
                strokeWidth = 2f,
                dashed = true,
                alpha = 0.9f * alpha,
            )
        }
        data.combinedPreviewDb?.let { preview ->
            drawSeries(
                data.frequenciesHz,
                preview,
                axis,
                padding,
                colors.secondary,
                strokeWidth = 1.6f,
                dashed = true,
                alpha = 0.75f * alpha,
            )
        }

        val netY = axis.yFor(data.netInputGainDb, plotTop, plotHeight)
        val gainLine = Path().apply {
            moveTo(plotLeft, netY)
            lineTo(plotLeft + plotWidth, netY)
        }
        drawPath(
            gainLine,
            colors.tertiary.copy(alpha = 0.55f * alpha),
            style = Stroke(
                width = 1f,
                pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(6f, 4f)),
            ),
        )
        val labelPaint = Paint().apply {
            color = colors.tertiary.copy(alpha = 0.8f * alpha).toArgb()
            textSize = 28f
            isAntiAlias = true
        }
        val gainText = buildString {
            append("gain ")
            val net = data.netInputGainDb
            if (net > 0f) append("+")
            append(String.format("%.1f", net))
            append(" dB")
        }
        drawContext.canvas.nativeCanvas.drawText(
            gainText,
            plotLeft + 6f,
            netY - 4f,
            labelPaint,
        )

        val nodePaint = Paint().apply {
            color = colors.onSurface.toArgb()
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
            isAntiAlias = true
        }
        nodeSections.forEachIndexed { index, band ->
            val nx = axis.xFor(band.frequencyHz, plotLeft, plotWidth)
            val ny = axis.yFor(band.gainDb, plotTop, plotHeight)
            val fill = bandColor(index)
            drawCircle(fill.copy(alpha = alpha), radius = 6f, center = androidx.compose.ui.geometry.Offset(nx, ny))
            drawCircle(
                color = colors.onSurface.copy(alpha = alpha),
                radius = 6f,
                center = androidx.compose.ui.geometry.Offset(nx, ny),
                style = Stroke(width = 1.2f),
            )
            nodePaint.color = colors.onSurface.copy(alpha = alpha).toArgb()
            drawContext.canvas.nativeCanvas.drawText(band.label, nx, ny + 7f, nodePaint)
        }
    }
}

private fun bandColor(index: Int): Color {
    val hue = ((0.55f + index * 0.13f) % 1f) * 360f
    return Color.hsl(hue, 0.65f, 0.58f)
}