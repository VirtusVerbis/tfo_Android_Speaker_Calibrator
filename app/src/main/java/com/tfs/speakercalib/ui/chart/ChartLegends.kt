package com.tfs.speakercalib.ui.chart

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
fun CollapsibleChartHelp(
    title: String = "How to read this chart",
    content: @Composable () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded },
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = MaterialTheme.typography.bodySmall)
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
            content()
        }
    }
}

@Composable
fun ChartLegendMeasured() {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            "Solid: measured L (bright) / R (dim), ±12 dB vs 250–1 kHz median",
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            "Shaded: repeat / noise uncertainty",
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            "Dashed accent: predicted after correction · Dotted: target · Top ticks: filter centres",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
fun ChartLegendEqualizer() {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            "Solid: designed correction (biquad sum) · Dashed: applied on device (32-band DP)",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
fun DeepBassEqualizerStrip(
    deepBassEnabled: Boolean,
    cornerHz: Float,
    modifier: Modifier = Modifier,
) {
    val cornerLabel = formatCornerHz(cornerHz)
    val line = if (deepBassEnabled) {
        "PEQ unchanged · Deep bass adds harmonic emphasis below ~$cornerLabel."
    } else {
        "PEQ unchanged · Deep bass off (harmonic emphasis below ~$cornerLabel when on)."
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        shape = MaterialTheme.shapes.small,
    ) {
        Text(
            text = line,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun formatCornerHz(hz: Float): String {
    return when {
        hz >= 1000f -> {
            val k = hz / 1000f
            if (k >= 10f) "${k.roundToInt()} kHz" else String.format("%.1f kHz", k)
        }
        hz >= 100f -> "${hz.roundToInt()} Hz"
        else -> String.format("%.0f Hz", hz)
    }
}