package it.giglio.claudefit.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import it.giglio.claudefit.domain.ChartSegments
import it.giglio.claudefit.domain.HeartSample
import it.giglio.claudefit.domain.HeartStats

/** Linea dei bpm nel tempo; s'interrompe dove manca il contatto o il segnale. */
@Composable
fun HeartChart(samples: List<HeartSample>, startMillis: Long, modifier: Modifier = Modifier) {
    val segments = remember(samples) { ChartSegments.split(samples) }
    val stats = remember(samples) { HeartStats.of(samples) }
    val lineColor = MaterialTheme.colorScheme.tertiary
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val measurer = rememberTextMeasurer()
    val description = stats?.let { "Grafico del battito: da ${it.min} a ${it.max} bpm, media ${it.average}" } ?: "Nessun dato di battito"

    Canvas(modifier.fillMaxWidth().height(220.dp).semantics { contentDescription = description }) {
        if (stats == null) return@Canvas
        val low = (stats.min - 5) / 10 * 10
        val high = ((stats.max + 14) / 10 * 10).coerceAtLeast(low + 20)
        val left = 36.dp.toPx()
        val bottom = size.height - 20.dp.toPx()
        val top = 8.dp.toPx()
        val from = samples.first().timeMillis
        val span = (samples.last().timeMillis - from).coerceAtLeast(1_000)
        fun x(t: Long) = left + (size.width - left - 4.dp.toPx()) * (t - from) / span
        fun y(bpm: Int) = bottom - (bottom - top) * (bpm - low) / (high - low)

        val interval = if (high - low > 60) 20 else 10
        for (value in low..high step interval) {
            drawLine(gridColor, Offset(left, y(value)), Offset(size.width, y(value)), 1.dp.toPx())
            val text = measurer.measure(value.toString(), labelStyle)
            drawText(text, topLeft = Offset(left - text.size.width - 6.dp.toPx(), y(value) - text.size.height / 2))
        }
        val first = measurer.measure(duration(from - startMillis), labelStyle)
        val last = measurer.measure(duration(samples.last().timeMillis - startMillis), labelStyle)
        drawText(first, topLeft = Offset(left, size.height - first.size.height))
        drawText(last, topLeft = Offset(size.width - last.size.width, size.height - last.size.height))

        for (segment in segments) {
            if (segment.size == 1) {
                drawCircle(lineColor, 2.dp.toPx(), Offset(x(segment[0].timeMillis), y(segment[0].bpm)))
                continue
            }
            val path = Path()
            segment.forEachIndexed { i, s ->
                if (i == 0) path.moveTo(x(s.timeMillis), y(s.bpm)) else path.lineTo(x(s.timeMillis), y(s.bpm))
            }
            drawPath(path, lineColor, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
