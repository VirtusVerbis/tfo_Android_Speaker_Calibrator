package com.tfs.speakercalib.ui.chart

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun MeasuredResponseChart(
    data: ProfileChartData,
    modifier: Modifier = Modifier,
) {
    val axis = remember { LogAxis(80f, 16_000f, -12f, 12f) }
    val padding = remember { PlotPadding() }
    val prepared = remember(data) {
        val relativeChannels = data.channels.map { channel ->
            FloatArray(channel.responseDb.size) { i -> channel.responseDb[i] - data.referenceDb }
        }
        val extras = mutableListOf<FloatArray>()
        data.predictedDb?.let { pred ->
            extras.add(FloatArray(pred.size) { i -> pred[i] - data.referenceDb })
        }
        data.targetAlignedDb?.let { target ->
            extras.add(FloatArray(target.size) { i -> target[i] - data.referenceDb })
        }
        val all = (relativeChannels + extras).toTypedArray()
        val (freq, downsampled) = downsample(data.frequenciesHz, *all)
        var index = 0
        val channelCount = relativeChannels.size
        val channelsOut = downsampled.subList(index, index + channelCount)
        index += channelCount
        val predictedOut = if (data.predictedDb != null) downsampled.getOrNull(index++) else null
        val targetOut = if (data.targetAlignedDb != null) downsampled.getOrNull(index) else null
        val uncertaintyOut = data.channels.mapIndexed { chIndex, channel ->
            channel.uncertaintyDb?.let { unc ->
                downsample(data.frequenciesHz, unc).second.first()
            }
        }
        PreparedMeasured(freq, channelsOut, uncertaintyOut, predictedOut, targetOut)
    }
    val colors = MaterialTheme.colorScheme
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(160.dp),
    ) {
        drawLogGrid(
            axis = axis,
            padding = padding,
            gridColor = colors.onSurfaceVariant,
            dbStep = 6f,
            frequencyTicksHz = listOf(100f, 1000f, 10_000f),
            frequencyLabels = listOf("100", "1k", "10k"),
            drawDbLabels = true,
        )
        drawFilterTicks(
            data.filterCenterHz,
            axis,
            padding,
            colors.primary,
        )
        data.channels.forEachIndexed { index, _ ->
            val rel = prepared.channelsRelative.getOrNull(index) ?: return@forEachIndexed
            val uncertainty = prepared.uncertainties.getOrNull(index)
            if (uncertainty != null && uncertainty.size == rel.size) {
                drawUncertaintyBand(
                    prepared.frequencies,
                    rel,
                    uncertainty,
                    axis,
                    padding,
                    colors.primary,
                )
            }
        }
        prepared.channelsRelative.forEachIndexed { index, rel ->
            drawSeries(
                prepared.frequencies,
                rel,
                axis,
                padding,
                if (index == 0) colors.onSurface else colors.onSurfaceVariant,
                strokeWidth = if (index == 0) 2.5f else 1.8f,
                alpha = if (index == 0) 0.95f else 0.7f,
            )
        }
        prepared.predictedRelative?.let { pred ->
            drawSeries(
                prepared.frequencies,
                pred,
                axis,
                padding,
                colors.primary,
                strokeWidth = 2f,
                dashed = true,
            )
        }
        prepared.targetRelative?.let { target ->
            drawSeries(
                prepared.frequencies,
                target,
                axis,
                padding,
                colors.onSurface,
                strokeWidth = 1.6f,
                dashed = true,
                alpha = 0.82f,
            )
        }
    }
}

private data class PreparedMeasured(
    val frequencies: FloatArray,
    val channelsRelative: List<FloatArray>,
    val uncertainties: List<FloatArray?>,
    val predictedRelative: FloatArray?,
    val targetRelative: FloatArray?,
)