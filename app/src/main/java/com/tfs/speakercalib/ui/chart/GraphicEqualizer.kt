package com.tfs.speakercalib.ui.chart

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import com.tfs.speakercalib.audio.PlaybackLimiterConfig
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max

val GraphicEqPreEqColor = Color(0xFF4DD0E1)
val GraphicEqPostEqColor = Color(0xFFFFB74D)
val GraphicEqInputGainColor = Color(0xFF90A4AE)
val GraphicEqDeepBassColor = Color(0xFFCE93D8)
val GraphicEqMbcColor = Color(0xFFE040FB)
val GraphicEqLimiterColor = Color(0xFFEF5350)
val GraphicEqSpectrumLowColor = Color(0xFF2979FF)
val GraphicEqSpectrumMidColor = Color(0xFF00E676)
val GraphicEqSpectrumHighColor = Color(0xFFFFEA00)
val GraphicEqSpectrumPeakColor = Color(0xFFFF1744)

private const val SPECTRUM_CELL_COUNT = 18
private const val RAINBOW_CYCLE_SEC = 24f

@Composable
fun GraphicEqualizerPanel(
    snapshot: GraphicEqSnapshot,
    spectrumBands: FloatArray,
    spectrumPeaks: FloatArray,
    graphicEqOverlayEnabled: Boolean,
    onGraphicEqOverlayEnabled: (Boolean) -> Unit,
    spectrumScale: SpectrumScale,
    onSpectrumScale: (SpectrumScale) -> Unit,
    spectrumRainbowEnabled: Boolean,
    onSpectrumRainbowEnabled: (Boolean) -> Unit,
    rainbowAnimating: Boolean,
    modifier: Modifier = Modifier,
) {
    var hueShiftDeg by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(spectrumRainbowEnabled, rainbowAnimating) {
        if (!spectrumRainbowEnabled) {
            hueShiftDeg = 0f
            return@LaunchedEffect
        }
        if (!rainbowAnimating) return@LaunchedEffect
        var lastNanos = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val dtSec = (now - lastNanos) / 1_000_000_000f
            lastNanos = now
            hueShiftDeg = (hueShiftDeg + dtSec * (360f / RAINBOW_CYCLE_SEC)) % 360f
        }
    }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Spectrum", style = MaterialTheme.typography.titleMedium)
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Graphic EQ", style = MaterialTheme.typography.bodyMedium)
                Switch(
                    checked = graphicEqOverlayEnabled,
                    onCheckedChange = onGraphicEqOverlayEnabled,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ScaleChip("Log", spectrumScale == SpectrumScale.Log) {
                onSpectrumScale(SpectrumScale.Log)
            }
            ScaleChip("Mel", spectrumScale == SpectrumScale.Mel) {
                onSpectrumScale(SpectrumScale.Mel)
            }
            ScaleChip("Rainbow", spectrumRainbowEnabled) {
                onSpectrumRainbowEnabled(!spectrumRainbowEnabled)
            }
        }
        GraphicEqualizerCanvas(
            snapshot = snapshot,
            spectrumBands = spectrumBands,
            spectrumPeaks = spectrumPeaks,
            graphicEqOverlayEnabled = graphicEqOverlayEnabled,
            spectrumScale = spectrumScale,
            hueShiftDeg = if (spectrumRainbowEnabled) hueShiftDeg else 0f,
        )
        SpectrumFrequencyLabels(scale = spectrumScale)
        CollapsibleChartHelp(title = "Color key") {
            GraphicEqColorKey(
                graphicEqOverlayEnabled = graphicEqOverlayEnabled,
                spectrumRainbowEnabled = spectrumRainbowEnabled,
            )
        }
    }
}

@Composable
private fun GraphicEqualizerCanvas(
    snapshot: GraphicEqSnapshot,
    spectrumBands: FloatArray,
    spectrumPeaks: FloatArray,
    graphicEqOverlayEnabled: Boolean,
    spectrumScale: SpectrumScale,
    hueShiftDeg: Float,
) {
    val axisMinDb = -18f
    val axisMaxDb = 12f
    val dim = if (snapshot.calibrationEnabled) 1f else 0.4f
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(168.dp)
            .background(
                Color(0xFF0B1220),
                RoundedCornerShape(8.dp),
            )
            .padding(horizontal = 8.dp, vertical = 8.dp),
    ) {
        val spectrumCount = spectrumBands.size.coerceAtLeast(SpectrumBands.BAND_COUNT)
        val plotHeight = size.height
        val gap = 1.2f
        val barWidth = ((size.width - gap * (spectrumCount - 1)) / spectrumCount).coerceAtLeast(1f)
        fun yFor(db: Float): Float {
            val v = db.coerceIn(axisMinDb, axisMaxDb)
            return ((axisMaxDb - v) / (axisMaxDb - axisMinDb)) * plotHeight
        }
        fun xForHz(hz: Float): Float =
            SpectrumBands.fractionForHz(hz, spectrumScale) * size.width
        val zeroY = yFor(0f)
        val eqEdges = GraphicEqSnapshot.bandEdges(snapshot.bandCount)

        for (i in 0 until spectrumCount) {
            val left = i * (barWidth + gap)
            drawSpectrumColumn(
                left = left,
                width = barWidth,
                plotHeight = plotHeight,
                live = spectrumBands.getOrElse(i) { 0f }.coerceIn(0f, 1f),
                peak = spectrumPeaks.getOrElse(i) { 0f }.coerceIn(0f, 1f),
                hueShiftDeg = hueShiftDeg,
            )
        }

        if (graphicEqOverlayEnabled && snapshot.bandCount > 0) {
            if (snapshot.mbcActive) {
                val lowRight = xForHz(PlaybackLimiterConfig.MBC_CROSSOVER_LOW_HZ)
                drawRect(
                    color = GraphicEqMbcColor.copy(alpha = 0.16f * dim),
                    topLeft = Offset(0f, 0f),
                    size = Size(lowRight, plotHeight),
                )
                drawRect(
                    color = GraphicEqMbcColor.copy(alpha = 0.09f * dim),
                    topLeft = Offset(lowRight, 0f),
                    size = Size((size.width - lowRight).coerceAtLeast(0f), plotHeight),
                )
            }
            for (i in 0 until snapshot.bandCount) {
                val left = xForHz(eqEdges[i])
                val right = xForHz(eqEdges[i + 1])
                val width = (right - left - 1f).coerceAtLeast(1.5f)
                drawSignedBar(
                    left = left,
                    width = width,
                    zeroY = zeroY,
                    db = snapshot.inputGainDb,
                    yFor = ::yFor,
                    color = GraphicEqInputGainColor.copy(alpha = 0.55f * dim),
                )
                drawSignedBar(
                    left = left + width * 0.18f,
                    width = width * 0.64f,
                    zeroY = zeroY,
                    db = snapshot.preEqDb.getOrElse(i) { 0f },
                    yFor = ::yFor,
                    color = GraphicEqPreEqColor.copy(alpha = 0.95f * dim),
                )
                val post = snapshot.postEqDb.getOrElse(i) { 0f }
                if (abs(post) > 0.05f) {
                    drawSignedBar(
                        left = left + width * 0.34f,
                        width = width * 0.32f,
                        zeroY = zeroY,
                        db = post,
                        yFor = ::yFor,
                        color = GraphicEqPostEqColor.copy(alpha = 0.95f * dim),
                    )
                }
                val deep = snapshot.deepBassDb.getOrElse(i) { 0f }
                if (deep > 0.05f) {
                    drawSignedBar(
                        left = left,
                        width = max(1.5f, width * 0.22f),
                        zeroY = zeroY,
                        db = deep,
                        yFor = ::yFor,
                        color = GraphicEqDeepBassColor.copy(alpha = 0.9f * dim),
                    )
                }
            }
        }

        if (graphicEqOverlayEnabled) {
            drawLine(
                color = Color.White.copy(alpha = 0.35f),
                start = Offset(0f, zeroY),
                end = Offset(size.width, zeroY),
                strokeWidth = 1f,
            )
            val ceilingY = 4f
            drawLine(
                color = GraphicEqLimiterColor.copy(alpha = 0.9f),
                start = Offset(0f, ceilingY),
                end = Offset(size.width, ceilingY),
                strokeWidth = 2f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)),
            )
            drawContext.canvas.nativeCanvas.drawText(
                "Limiter ${"%.1f".format(snapshot.limiterCeilingDbfs)} dBFS",
                4f,
                ceilingY + 22f,
                android.graphics.Paint().apply {
                    color = android.graphics.Color.argb(220, 239, 83, 80)
                    textSize = 22f
                    isAntiAlias = true
                },
            )
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSpectrumColumn(
    left: Float,
    width: Float,
    plotHeight: Float,
    live: Float,
    peak: Float,
    hueShiftDeg: Float,
) {
    val cellGap = 1.1f
    val cellHeight = ((plotHeight - cellGap * (SPECTRUM_CELL_COUNT - 1)) / SPECTRUM_CELL_COUNT)
        .coerceAtLeast(1f)
    val liveCells = ceil(live * SPECTRUM_CELL_COUNT).toInt().coerceIn(0, SPECTRUM_CELL_COUNT)
    val peakCells = ceil(peak * SPECTRUM_CELL_COUNT).toInt().coerceIn(0, SPECTRUM_CELL_COUNT)
    for (cell in 0 until SPECTRUM_CELL_COUNT) {
        val level = (cell + 1).toFloat() / SPECTRUM_CELL_COUNT
        val top = plotHeight - (cell + 1) * cellHeight - cell * cellGap
        val color = spectrumCellColor(level, hueShiftDeg)
        val litLive = cell < liveCells
        val litPeak = cell < peakCells
        val alpha = when {
            litLive -> 0.95f
            litPeak -> 0.32f
            else -> 0.10f
        }
        drawRect(
            color = color.copy(alpha = alpha),
            topLeft = Offset(left, top),
            size = Size(width, cellHeight),
        )
    }
}

internal fun spectrumCellColor(level: Float, hueShiftDeg: Float = 0f): Color {
    val t = level.coerceIn(0f, 1f)
    val base = when {
        t < 0.45f -> lerp(GraphicEqSpectrumLowColor, GraphicEqSpectrumMidColor, t / 0.45f)
        t < 0.70f -> lerp(GraphicEqSpectrumMidColor, GraphicEqSpectrumHighColor, (t - 0.45f) / 0.25f)
        t < 0.88f -> lerp(GraphicEqSpectrumHighColor, Color(0xFFFF9100), (t - 0.70f) / 0.18f)
        else -> lerp(Color(0xFFFF9100), GraphicEqSpectrumPeakColor, (t - 0.88f) / 0.12f)
    }
    return if (hueShiftDeg == 0f) base else rotateHue(base, hueShiftDeg)
}

internal fun rotateHue(color: Color, degrees: Float): Color {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(color.toArgb(), hsv)
    hsv[0] = (hsv[0] + degrees).mod(360f)
    return Color(android.graphics.Color.HSVToColor((color.alpha * 255f).toInt(), hsv))
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSignedBar(
    left: Float,
    width: Float,
    zeroY: Float,
    db: Float,
    yFor: (Float) -> Float,
    color: Color,
) {
    if (abs(db) < 0.04f) return
    val y = yFor(db)
    val top = minOf(zeroY, y)
    val height = abs(y - zeroY).coerceAtLeast(1f)
    drawRect(
        color = color,
        topLeft = Offset(left, top),
        size = Size(width, height),
    )
}

@Composable
private fun ScaleChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        text = label,
        modifier = Modifier.clickable(onClick = onClick),
        style = MaterialTheme.typography.bodyMedium,
        color = if (selected) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
    )
}

@Composable
private fun SpectrumFrequencyLabels(scale: SpectrumScale) {
    val ticks = listOf(50f to "50", 200f to "200", 1_000f to "1k", 5_000f to "5k", 16_000f to "16k")
    BoxWithConstraints(modifier = Modifier.fillMaxWidth().height(16.dp)) {
        val width = maxWidth
        ticks.forEach { (hz, label) ->
            val fraction = SpectrumBands.fractionForHz(hz, scale)
            Text(
                text = label,
                modifier = Modifier.offset(x = width * fraction - 10.dp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun GraphicEqColorKey(
    graphicEqOverlayEnabled: Boolean,
    spectrumRainbowEnabled: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (spectrumRainbowEnabled) {
            ColorKeyRow(GraphicEqSpectrumMidColor, "Rainbow palette (shifting)")
            ColorKeyRow(GraphicEqSpectrumMidColor.copy(alpha = 0.32f), "Peak hold")
        } else {
            ColorKeyRow(GraphicEqSpectrumLowColor, "Spectrum low")
            ColorKeyRow(GraphicEqSpectrumMidColor, "Spectrum mid")
            ColorKeyRow(GraphicEqSpectrumHighColor, "Spectrum high")
            ColorKeyRow(GraphicEqSpectrumPeakColor, "Spectrum peak")
            ColorKeyRow(GraphicEqSpectrumMidColor.copy(alpha = 0.32f), "Peak hold")
        }
        if (graphicEqOverlayEnabled) {
            ColorKeyRow(GraphicEqPreEqColor, "Calibration (PreEQ)")
            ColorKeyRow(GraphicEqPostEqColor, "Loudness (PostEQ)")
            ColorKeyRow(GraphicEqInputGainColor, "Input gain")
            ColorKeyRow(GraphicEqDeepBassColor, "Deep bass (approx.)")
            ColorKeyRow(GraphicEqMbcColor, "MBC region")
            ColorKeyRow(GraphicEqLimiterColor, "Limiter ceiling")
        }
    }
}

@Composable
private fun ColorKeyRow(color: Color, label: String) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .background(color, CircleShape),
        )
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
