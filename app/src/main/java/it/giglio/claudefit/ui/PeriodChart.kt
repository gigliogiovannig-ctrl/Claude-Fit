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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import it.giglio.claudefit.domain.Period
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/**
 * Un giorno del grafico. Con [average] è l'intervallo da [low] a [high] con un punto sulla media,
 * altrimenti una barra che parte dalla base. [reading] è il testo mostrato toccandolo.
 */
data class PeriodBar(val date: LocalDate, val low: Float, val high: Float, val average: Float?, val reading: String)

private val LEFT = 36.dp
private val RIGHT = 8.dp

private fun PointerInputScope.nearest(bars: List<PeriodBar>, period: Period, today: LocalDate, x: Float): PeriodBar? {
    val slot = (size.width - LEFT.toPx() - RIGHT.toPx()) / period.days
    val day = (x - LEFT.toPx()) / slot - 0.5f
    return bars.minByOrNull { abs(ChronoUnit.DAYS.between(period.first(today), it.date) - day) }
}

/** La colonna toccata: accanto sì, perché nel mese sono sottili, ma non lontano. */
private fun PointerInputScope.touched(bars: List<PeriodBar>, period: Period, today: LocalDate, x: Float): PeriodBar? {
    val bar = nearest(bars, period, today, x) ?: return null
    val slot = (size.width - LEFT.toPx() - RIGHT.toPx()) / period.days
    val center = LEFT.toPx() + slot * (ChronoUnit.DAYS.between(period.first(today), bar.date) + 0.5f)
    return bar.takeIf { abs(x - center) <= maxOf(slot / 2, 20.dp.toPx()) }
}

/**
 * Una colonna per giorno; i giorni senza dati restano vuoti.
 * Con [onOpen] il tocco su una colonna la apre: la scelta ([opened]) la tiene chi chiama.
 */
@Composable
fun PeriodChart(
    period: Period,
    today: LocalDate,
    bars: List<PeriodBar>,
    axis: IntProgression,
    color: Color,
    description: String,
    modifier: Modifier = Modifier,
    axisLabel: (Int) -> String = Int::toString,
    opened: LocalDate? = null,
    onOpen: ((LocalDate) -> Unit)? = null,
) {
    var read by remember(bars, today) { mutableStateOf<PeriodBar?>(null) }
    val selected = if (onOpen == null) read else bars.find { it.date == opened }
    val open by rememberUpdatedState(onOpen)
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val surface = MaterialTheme.colorScheme.surfaceContainerHighest
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val measurer = rememberTextMeasurer()

    Text(selected?.reading ?: if (onOpen == null) "Tocca un giorno per leggere i valori" else "Tocca una colonna per aprire i dettagli", style = MaterialTheme.typography.bodyMedium)
    Canvas(
        modifier.fillMaxWidth().height(180.dp)
            .semantics {
                contentDescription = description
                if (onOpen != null) customActions = bars.map { bar ->
                    CustomAccessibilityAction(bar.reading) { onOpen(bar.date); true }
                }
            }
            .pointerInput(bars, today) { 
                detectTapGestures {
                    val action = open
                    if (action == null) read = nearest(bars, period, today, it.x)
                    else touched(bars, period, today, it.x)?.let { bar -> action(bar.date) }
                }
            }
            .pointerInput(bars, today) {
                if (open == null) detectHorizontalDragGestures { change, _ -> read = nearest(bars, period, today, change.position.x) }
            },
    ) {
        val left = LEFT.toPx()
        val right = size.width - RIGHT.toPx()
        val top = 8.dp.toPx()
        val bottom = size.height - 20.dp.toPx()
        val slot = (right - left) / period.days
        val width = minOf(slot * 0.6f, 14.dp.toPx())
        fun x(date: LocalDate) = left + slot * (ChronoUnit.DAYS.between(period.first(today), date) + 0.5f)
        fun y(value: Float) = bottom - (bottom - top) * (value - axis.first) / (axis.last - axis.first)

        for (value in axis) {
            drawLine(gridColor, Offset(left, y(value.toFloat())), Offset(right, y(value.toFloat())), 1.dp.toPx())
            val text = measurer.measure(axisLabel(value), labelStyle)
            drawText(text, topLeft = Offset(left - text.size.width - 6.dp.toPx(), y(value.toFloat()) - text.size.height / 2))
        }
        // Nel mese un'etichetta ogni sette giorni, contando da oggi.
        for (daysAgo in 0 until period.days step if (period == Period.WEEK) 1 else 7) {
            val date = today.minusDays(daysAgo.toLong())
            val text = measurer.measure(if (period == Period.WEEK) weekday(date) else dayMonth(date), labelStyle)
            val start = (x(date) - text.size.width / 2).coerceAtMost(size.width - text.size.width)
            drawText(text, topLeft = Offset(start, size.height - text.size.height))
        }

        for (bar in bars) {
            val alpha = if (selected == null || selected == bar) 1f else 0.4f
            val center = x(bar.date)
            if (bar.average == null) {
                val radius = CornerRadius(minOf(4.dp.toPx(), width / 2))
                val shape = RoundRect(
                    Rect(center - width / 2, y(bar.high), center + width / 2, bottom),
                    topLeft = radius, topRight = radius,
                )
                drawPath(Path().apply { addRoundRect(shape) }, color, alpha)
            } else {
                drawRoundRect(
                    color, Offset(center - width / 2, y(bar.high)), Size(width, y(bar.low) - y(bar.high)),
                    CornerRadius(width / 2), alpha = 0.35f * alpha,
                )
                drawCircle(surface, width / 2 + 1.dp.toPx(), Offset(center, y(bar.average)))
                drawCircle(color, width / 2, Offset(center, y(bar.average)), alpha)
            }
        }
    }
}
