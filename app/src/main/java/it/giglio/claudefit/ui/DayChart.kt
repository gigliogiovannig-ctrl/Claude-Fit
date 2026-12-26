package it.giglio.claudefit.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import it.giglio.claudefit.domain.HealthChart
import it.giglio.claudefit.domain.HealthKind
import it.giglio.claudefit.domain.Measurement
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs

private const val DAY_MINUTES = 24 * 60
private val LEFT = 36.dp
private val RIGHT = 8.dp

private fun Measurement.minuteOfDay(): Int =
    Instant.ofEpochMilli(timeMillis).atZone(ZoneId.systemDefault()).toLocalTime().toSecondOfDay() / 60

private fun PointerInputScope.nearest(points: List<Measurement>, x: Float): Measurement? {
    val minute = (x - LEFT.toPx()) / (size.width - LEFT.toPx() - RIGHT.toPx()) * DAY_MINUTES
    return points.minByOrNull { abs(it.minuteOfDay() - minute) }
}

/** Misure di un giorno da mezzanotte a mezzanotte. Toccando o trascinando si legge il valore più vicino. */
@Composable
fun DayChart(kind: HealthKind, points: List<Measurement>, modifier: Modifier = Modifier) {
    val segments = remember(points) { HealthChart.split(points) }
    var selected by remember(points) { mutableStateOf<Measurement?>(null) }
    val lineColor = if (kind == HealthKind.HEART_RATE) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val cursorColor = MaterialTheme.colorScheme.onSurfaceVariant
    val surface = MaterialTheme.colorScheme.surfaceContainerHighest
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val measurer = rememberTextMeasurer()
    val description = if (points.isEmpty()) "Nessuna misura" else
        "Grafico ${kind.label.lowercase()} del giorno: da ${kind.format(points.minOf { it.value })} a ${kind.format(points.maxOf { it.value })}"

    Text(
        selected?.let { "${shortTime(it.timeMillis)} · ${kind.format(it.value)}" } ?: "Tocca il grafico per leggere un valore",
        style = MaterialTheme.typography.bodyMedium,
    )
    Canvas(
        modifier.fillMaxWidth().height(200.dp)
            .semantics { contentDescription = description }
            .pointerInput(points) { detectTapGestures { selected = nearest(points, it.x) } }
            .pointerInput(points) { detectHorizontalDragGestures { change, _ -> selected = nearest(points, change.position.x) } },
    ) {
        if (points.isEmpty()) return@Canvas
        val axis = HealthChart.axis(kind, points.minOf { it.value }, points.maxOf { it.value })
        val left = LEFT.toPx()
        val right = size.width - RIGHT.toPx()
        val top = 8.dp.toPx()
        val bottom = size.height - 20.dp.toPx()
        fun x(minute: Int) = left + (right - left) * minute / DAY_MINUTES
        fun y(value: Int) = bottom - (bottom - top) * (value - axis.first) / (axis.last - axis.first)
        fun offset(m: Measurement) = Offset(x(m.minuteOfDay()), y(m.value))

        for (value in axis) {
            drawLine(gridColor, Offset(left, y(value)), Offset(right, y(value)), 1.dp.toPx())
            val text = measurer.measure(value.toString(), labelStyle)
            drawText(text, topLeft = Offset(left - text.size.width - 6.dp.toPx(), y(value) - text.size.height / 2))
        }
        for (hour in 0..24 step 6) {
            val text = measurer.measure("%02d".format(hour), labelStyle)
            val start = (x(hour * 60) - text.size.width / 2).coerceAtMost(size.width - text.size.width)
            drawText(text, topLeft = Offset(start, size.height - text.size.height))
        }

        for (segment in segments) {
            val path = Path()
            segment.forEachIndexed { i, m ->
                val p = offset(m)
                if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
            }
            drawPath(path, lineColor, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        // Con poche misure i punti mostrano dove sono i dati reali.
        val sparse = points.size <= 48
        for (segment in segments) {
            if (sparse || segment.size == 1) segment.forEach { drawCircle(lineColor, 3.dp.toPx(), offset(it)) }
        }
        selected?.let {
            val p = offset(it)
            drawLine(cursorColor, Offset(p.x, top), Offset(p.x, bottom), 1.dp.toPx())
            drawCircle(surface, 7.dp.toPx(), p)
            drawCircle(lineColor, 5.dp.toPx(), p)
        }
    }
}
