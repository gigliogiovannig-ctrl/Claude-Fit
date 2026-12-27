package it.giglio.claudefit.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.giglio.claudefit.domain.CompareSeries
import it.giglio.claudefit.domain.HealthChart
import it.giglio.claudefit.domain.HealthKind
import it.giglio.claudefit.domain.Period
import java.time.LocalDate

/** Intervallo del confronto; [period] è null per la giornata di oggi. */
enum class CompareRange(val label: String, val period: Period?) {
    TODAY("Oggi", null),
    WEEK("Settimana", Period.WEEK),
    MONTH("Mese", Period.MONTH),
}

@Composable
fun CompareScreen(model: MainViewModel, modifier: Modifier = Modifier) {
    val today by model.today.collectAsStateWithLifecycle()
    var range by rememberSaveable { mutableStateOf(CompareRange.TODAY) }
    val series = HealthKind.entries.map { kind ->
        val period = range.period
        if (period == null) {
            val points by remember(kind, today) { model.healthDay(kind, today) }.collectAsStateWithLifecycle(null)
            points?.let { remember(it) { CompareSeries.day(kind, it) } }
        } else {
            val days by remember(kind) { model.healthDays(kind) }.collectAsStateWithLifecycle(null)
            days?.let { remember(it, period, today) { CompareSeries.period(kind, it, period, today) } }
        }
    }
    CompareContent(range, today, series.filterNotNull().takeIf { it.size == series.size }, { range = it }, modifier)
}

/** [series] è null finché i dati non sono stati letti dal database. */
@Composable
fun CompareContent(
    range: CompareRange,
    today: LocalDate,
    series: List<CompareSeries>?,
    onRange: (CompareRange) -> Unit,
    modifier: Modifier = Modifier,
) {
    ScreenColumn("Confronto", modifier) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            CompareRange.entries.forEachIndexed { i, item ->
                SegmentedButton(
                    selected = item == range,
                    onClick = { onRange(item) },
                    shape = SegmentedButtonDefaults.itemShape(i, CompareRange.entries.size),
                    icon = {},
                ) { Text(item.label, maxLines = 1) }
            }
        }
        if (series != null) Section {
            if (series.all { it.points.isEmpty() }) {
                Text(if (range == CompareRange.TODAY) "Nessuna misura oggi." else "Nessuna misura.")
            } else {
                CompareChart(range, today, series)
                Text(
                    if (range == CompareRange.TODAY) "Ogni misura ha la propria scala; l'ora è la stessa per tutte."
                    else "Punto: media del giorno. Barra: dal minimo al massimo. Ogni misura ha la propria scala.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

private val LEFT = 36.dp
private val RIGHT = 8.dp
private val HEADER = 28.dp
private val PLOT = 104.dp
private val GAP = 16.dp
private val FOOTER = 20.dp

private fun PointerInputScope.position(x: Float): Float =
    ((x - LEFT.toPx()) / (size.width - LEFT.toPx() - RIGHT.toPx())).coerceIn(0f, 1f)

/** Tre fasce, una per misura, con lo stesso asse del tempo: toccando si leggono i tre valori dello stesso momento. */
@Composable
private fun CompareChart(range: CompareRange, today: LocalDate, series: List<CompareSeries>) {
    // Resta fermo se arrivano nuovi dati, ma non se cambia l'intervallo.
    var touched by remember(range, today) { mutableStateOf<Float?>(null) }
    val period = range.period
    val slots = period?.days ?: (24 * 12) // un giorno, oppure 5 minuti
    val slot = touched?.let { (it * slots).toInt().coerceAtMost(slots - 1) }
    val cursor = slot?.let { if (period == null) it.toFloat() / slots else (it + 0.5f) / slots }
    // Lo stress viene misurato ogni 30 minuti: più lontano di così non è lo stesso momento.
    val tolerance = if (period == null) 30f / (24 * 60) else 0.5f / slots
    val moment = slot?.let { if (period == null) "%02d:%02d".format(it / 12, it % 12 * 5) else shortDate(period.first(today).plusDays(it.toLong())) }

    val colors = series.map { it.kind.color }
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val cursorColor = MaterialTheme.colorScheme.onSurfaceVariant
    val surface = MaterialTheme.colorScheme.surfaceContainerHighest
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val titleStyle = MaterialTheme.typography.titleSmall.copy(color = MaterialTheme.colorScheme.onSurface)
    val measurer = rememberTextMeasurer()

    fun reading(s: CompareSeries): String {
        val at = cursor ?: return s.average?.let { "media ${s.kind.format(it)}" } ?: "nessuna misura"
        val point = s.near(at, tolerance) ?: return "–"
        return if (period == null) s.kind.format(point.value) else "media ${s.kind.format(point.value)} (${point.low}–${point.high})"
    }

    Text(moment ?: "Tocca il grafico per confrontare i valori", style = MaterialTheme.typography.bodyMedium)
    Canvas(
        Modifier.fillMaxWidth().height((HEADER + PLOT) * series.size + GAP * (series.size - 1) + FOOTER)
            .semantics {
                contentDescription = "Confronto, ${range.label.lowercase()}${moment?.let { ", $it" }.orEmpty()}: " +
                    series.joinToString { "${it.kind.label} ${reading(it)}" }
            }
            .pointerInput(range, today) { detectTapGestures { touched = position(it.x) } }
            .pointerInput(range, today) { detectHorizontalDragGestures { change, _ -> touched = position(change.position.x) } },
    ) {
        val left = LEFT.toPx()
        val right = size.width - RIGHT.toPx()
        fun x(at: Float) = left + (right - left) * at
        fun top(i: Int) = (HEADER + (HEADER + PLOT + GAP) * i).toPx()
        val plot = PLOT.toPx()

        series.forEachIndexed { i, s ->
            val top = top(i)
            val title = measurer.measure(s.kind.label, titleStyle)
            drawText(title, topLeft = Offset(0f, top - HEADER.toPx()))
            val value = measurer.measure(reading(s), titleStyle)
            drawText(value, topLeft = Offset(size.width - value.size.width, top - HEADER.toPx()))

            // Il cursore salta le intestazioni, per non coprire i valori.
            if (cursor != null) drawLine(cursorColor, Offset(x(cursor), top), Offset(x(cursor), top + plot), 1.dp.toPx())

            val points = s.points
            if (points.isEmpty()) {
                drawLine(gridColor, Offset(left, top + plot), Offset(right, top + plot), 1.dp.toPx())
                return@forEachIndexed
            }
            val full = HealthChart.axis(s.kind, points.minOf { it.low }, points.maxOf { it.high })
            fun y(v: Int) = top + plot - plot * (v - full.first) / (full.last - full.first)
            // Fasce basse: bastano i limiti e il centro della scala.
            for (v in listOf(full.first, (full.first + full.last) / 2, full.last)) {
                drawLine(gridColor, Offset(left, y(v)), Offset(right, y(v)), 1.dp.toPx())
                val text = measurer.measure(v.toString(), labelStyle)
                drawText(text, topLeft = Offset(left - text.size.width - 6.dp.toPx(), y(v) - text.size.height / 2))
            }

            val color = colors[i]
            if (period == null) {
                val sparse = points.size <= 48
                for (run in s.runs) {
                    val path = Path()
                    run.forEachIndexed { n, p -> if (n == 0) path.moveTo(x(p.at), y(p.value)) else path.lineTo(x(p.at), y(p.value)) }
                    drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                    if (sparse || run.size == 1) run.forEach { drawCircle(color, 3.dp.toPx(), Offset(x(it.at), y(it.value))) }
                }
            } else {
                val width = minOf((right - left) / slots * 0.6f, 12.dp.toPx())
                for (p in points) {
                    drawRoundRect(
                        color, Offset(x(p.at) - width / 2, y(p.high)), Size(width, y(p.low) - y(p.high)),
                        CornerRadius(width / 2), alpha = 0.35f,
                    )
                    drawCircle(surface, width / 2 + 1.dp.toPx(), Offset(x(p.at), y(p.value)))
                    drawCircle(color, width / 2, Offset(x(p.at), y(p.value)))
                }
            }
            val selected = cursor?.let { s.near(it, tolerance) }
            if (selected != null && period == null) {
                val center = Offset(x(selected.at), y(selected.value))
                drawCircle(surface, 6.dp.toPx(), center)
                drawCircle(color, 4.dp.toPx(), center)
            }
        }

        fun label(at: Float, text: String) {
            val layout = measurer.measure(text, labelStyle)
            val start = (x(at) - layout.size.width / 2).coerceAtMost(size.width - layout.size.width)
            drawText(layout, topLeft = Offset(start, size.height - layout.size.height))
        }
        if (period == null) {
            for (hour in 0..24 step 6) label(hour / 24f, "%02d".format(hour))
        } else {
            // Nel mese un'etichetta ogni sette giorni, contando da oggi.
            for (daysAgo in 0 until period.days step if (period == Period.WEEK) 1 else 7) {
                val date = today.minusDays(daysAgo.toLong())
                label((period.days - daysAgo - 0.5f) / period.days, if (period == Period.WEEK) weekday(date) else dayMonth(date))
            }
        }
    }
}
