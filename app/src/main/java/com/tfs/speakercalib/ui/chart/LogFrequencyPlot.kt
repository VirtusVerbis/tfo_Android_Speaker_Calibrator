package com.tfs.speakercalib.ui.chart

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import kotlin.math.ceil
import kotlin.math.ln
import kotlin.math.min

data class PlotPadding(
    val left: Float = 36f,
    val right: Float = 8f,
    val top: Float = 8f,
    val bottom: Float = 22f,
)

data class LogAxis(
    val minHz: Float,
    val maxHz: Float,
    val minDb: Float,
    val maxDb: Float,
) {
    fun xFor(frequency: Float, plotLeft: Float, plotWidth: Float): Float {
        val f = frequency.coerceIn(minHz, maxHz)
        val ratio = ln(f / minHz) / ln(maxHz / minHz)
        return plotLeft + ratio * plotWidth
    }

    fun yFor(db: Float, plotTop: Float, plotHeight: Float): Float {
        val v = db.coerceIn(minDb, maxDb)
        return plotTop + ((maxDb - v) / (maxDb - minDb)) * plotHeight
    }
}

fun DrawScope.drawLogGrid(
    axis: LogAxis,
    padding: PlotPadding,
    gridColor: Color,
    dbStep: Float = 6f,
    labeledDbStep: Float? = null,
    frequencyTicksHz: List<Float> = listOf(100f, 1000f, 10_000f),
    frequencyLabels: List<String>? = null,
    drawDbLabels: Boolean = false,
) {
    val plotLeft = padding.left
    val plotTop = padding.top
    val plotWidth = size.width - padding.left - padding.right
    val plotHeight = size.height - padding.top - padding.bottom
    if (plotWidth <= 0f || plotHeight <= 0f) return

    frequencyTicksHz.forEachIndexed { index, hz ->
        if (hz in axis.minHz..axis.maxHz) {
            val x = axis.xFor(hz, plotLeft, plotWidth)
            drawLine(
                gridColor.copy(alpha = 0.22f),
                Offset(x, plotTop),
                Offset(x, plotTop + plotHeight),
                strokeWidth = 1f,
            )
            frequencyLabels?.getOrNull(index)?.let { label ->
                val paint = android.graphics.Paint().apply {
                    color = gridColor.copy(alpha = 0.7f).toArgb()
                    textSize = 24f
                    textAlign = android.graphics.Paint.Align.CENTER
                    isAntiAlias = true
                }
                drawContext.canvas.nativeCanvas.drawText(
                    label,
                    x,
                    plotTop + plotHeight + 20f,
                    paint,
                )
            }
        }
    }

    var tick = ceil(axis.minDb / dbStep) * dbStep
    val labelStep = labeledDbStep ?: dbStep
    while (tick <= axis.maxDb) {
        val y = axis.yFor(tick, plotTop, plotHeight)
        val alpha = when {
            tick == 0f -> 0.55f
            dbStep <= 3f -> if (tick % 6f == 0f) 0.2f else 0.16f
            else -> 0.2f
        }
        drawLine(
            gridColor.copy(alpha = alpha),
            Offset(plotLeft, y),
            Offset(plotLeft + plotWidth, y),
            strokeWidth = 1f,
        )
        if (drawDbLabels && tick % labelStep == 0f) {
            val text = buildString {
                if (tick > 0f) append("+")
                append(tick.toInt())
            }
            val paint = android.graphics.Paint().apply {
                color = gridColor.copy(alpha = 0.7f).toArgb()
                textSize = 24f
                textAlign = android.graphics.Paint.Align.RIGHT
                isAntiAlias = true
            }
            drawContext.canvas.nativeCanvas.drawText(text, plotLeft - 6f, y + 6f, paint)
        }
        tick += dbStep
    }
}

fun DrawScope.drawSeries(
    frequencies: FloatArray,
    values: FloatArray,
    axis: LogAxis,
    padding: PlotPadding,
    color: Color,
    strokeWidth: Float = 2f,
    dashed: Boolean = false,
    alpha: Float = 1f,
    yOffset: Float = 0f,
) {
    if (frequencies.isEmpty() || values.isEmpty()) return
    val plotLeft = padding.left
    val plotTop = padding.top
    val plotWidth = size.width - padding.left - padding.right
    val plotHeight = size.height - padding.top - padding.bottom
    val count = min(frequencies.size, values.size)
    val path = Path()
    var started = false
    for (i in 0 until count) {
        val hz = frequencies[i]
        if (hz < axis.minHz || hz > axis.maxHz) continue
        val x = axis.xFor(hz, plotLeft, plotWidth)
        val y = axis.yFor(values[i] + yOffset, plotTop, plotHeight)
        if (!started) {
            path.moveTo(x, y)
            started = true
        } else {
            path.lineTo(x, y)
        }
    }
    if (!started) return
    val effect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(12f, 8f)) else null
    drawPath(
        path,
        color.copy(alpha = alpha),
        style = Stroke(width = strokeWidth, cap = StrokeCap.Round, pathEffect = effect),
    )
}

fun DrawScope.drawUncertaintyBand(
    frequencies: FloatArray,
    center: FloatArray,
    uncertainty: FloatArray,
    axis: LogAxis,
    padding: PlotPadding,
    fillColor: Color,
    referenceDb: Float = 0f,
) {
    val plotLeft = padding.left
    val plotTop = padding.top
    val plotWidth = size.width - padding.left - padding.right
    val plotHeight = size.height - padding.top - padding.bottom
    val count = min(min(frequencies.size, center.size), uncertainty.size)
    if (count < 2) return
    val path = Path()
    for (i in 0 until count) {
        val hz = frequencies[i]
        if (hz < axis.minHz || hz > axis.maxHz) continue
        val x = axis.xFor(hz, plotLeft, plotWidth)
        val y = axis.yFor(center[i] - referenceDb + uncertainty[i], plotTop, plotHeight)
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    for (i in count - 1 downTo 0) {
        val hz = frequencies[i]
        if (hz < axis.minHz || hz > axis.maxHz) continue
        val x = axis.xFor(hz, plotLeft, plotWidth)
        val y = axis.yFor(center[i] - referenceDb - uncertainty[i], plotTop, plotHeight)
        path.lineTo(x, y)
    }
    path.close()
    drawPath(path, fillColor.copy(alpha = 0.18f))
}

fun DrawScope.drawFilterTicks(
    filterCenterHz: FloatArray,
    axis: LogAxis,
    padding: PlotPadding,
    tickColor: Color,
) {
    if (filterCenterHz.isEmpty()) return
    val plotLeft = padding.left
    val plotTop = padding.top
    val plotWidth = size.width - padding.left - padding.right
    filterCenterHz.forEach { hz ->
        if (hz < axis.minHz || hz > axis.maxHz) return@forEach
        val x = axis.xFor(hz, plotLeft, plotWidth)
        drawLine(
            tickColor.copy(alpha = 0.62f),
            Offset(x, plotTop),
            Offset(x, plotTop + 7f),
            strokeWidth = 1.5f,
        )
    }
}

fun downsample(frequencies: FloatArray, vararg series: FloatArray, maxPoints: Int = 200): Pair<FloatArray, List<FloatArray>> {
    if (frequencies.size <= maxPoints) return frequencies to series.map { it.copyOf() }
    val step = frequencies.size.toFloat() / maxPoints
    val indices = (0 until maxPoints).map { (it * step).toInt().coerceAtMost(frequencies.lastIndex) }
    val f = FloatArray(indices.size) { frequencies[indices[it]] }
    val out = series.map { s -> FloatArray(indices.size) { s.getOrElse(indices[it]) { 0f } } }
    return f to out
}