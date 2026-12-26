package it.giglio.claudefit.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.giglio.claudefit.ble.LinkState
import it.giglio.claudefit.data.HistorySync
import it.giglio.claudefit.domain.LinkItem
import it.giglio.claudefit.domain.Period
import it.giglio.claudefit.domain.SleepNight
import it.giglio.claudefit.domain.SleepPhase
import it.giglio.claudefit.domain.SleepStage
import java.time.LocalDate
import kotlin.math.ceil
import kotlin.math.roundToInt

private const val RECENT_NIGHTS = 3

@Composable
fun SleepScreen(model: MainViewModel, modifier: Modifier = Modifier) {
    val state by model.client.state.collectAsStateWithLifecycle()
    val sync by model.historySync.collectAsStateWithLifecycle()
    val links by model.links.collectAsStateWithLifecycle()
    val measure by model.measuring.collectAsStateWithLifecycle()
    val nights by model.nights.collectAsStateWithLifecycle()
    val today by model.today.collectAsStateWithLifecycle()
    var selected by rememberSaveable { mutableStateOf<Long?>(null) }
    var all by rememberSaveable { mutableStateOf(false) }

    SleepContent(
        LinkItem.SLEEP in links, state, sync, measure?.running == true, today, nights, selected?.let(LocalDate::ofEpochDay), all,
        onRefresh = { model.refreshHistory() },
        onNight = { date -> selected = date.toEpochDay().takeIf { it != selected } },
        onAll = { all = !all },
        modifier = modifier,
    )
}

/** Le notti, con i dettagli solo per quella scelta; sotto, le ore dormite nella settimana e nel mese. */
@Composable
fun SleepContent(
    enabled: Boolean,
    state: LinkState,
    sync: HistorySync,
    measuring: Boolean,
    today: LocalDate,
    nights: List<SleepNight>?,
    selected: LocalDate?,
    all: Boolean,
    onRefresh: () -> Unit,
    onNight: (LocalDate) -> Unit,
    onAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Text("Sonno", style = MaterialTheme.typography.headlineMedium) }
        if (nights?.isEmpty() == true) item {
            Text(
                "Nessuna notte salvata. Indossa l'orologio mentre dormi: conserva le ultime tre notti " +
                    "e Claude Fit le copia qui a ogni collegamento.",
            )
        }
        if (!nights.isNullOrEmpty()) item {
            Text("Tocca una notte per vedere le fasi.", style = MaterialTheme.typography.bodyMedium)
        }
        val shown = nights.orEmpty().let { if (all) it else it.take(RECENT_NIGHTS) }
        items(shown, key = { it.date.toEpochDay() }) { night ->
            val open = night.date == selected
            Card(
                Modifier.fillMaxWidth(),
                border = if (open) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
            ) {
                Column(Modifier.fillMaxWidth().clickable { onNight(night.date) }.padding(16.dp)) {
                    Text(nightTitle(night.date), style = MaterialTheme.typography.titleMedium)
                    Text(
                        "${hoursMinutes(night.asleep)} di sonno · ${shortTime(night.start)}–${shortTime(night.end)}",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (open) NightDetail(night)
            }
        }
        if (nights.orEmpty().size > RECENT_NIGHTS) item {
            TextButton(onClick = onAll) { Text(if (all) "Mostra solo le ultime" else "Mostra tutte le notti") }
        }
        if (nights != null) items(Period.entries, key = { it.name }) { SleepPeriod(it, today, nights) }
        item { SyncSection("sonno", enabled, sync.sleepAnswered, state, sync, onRefresh, busy = measuring) }
    }
}

@Composable
private fun SleepPeriod(period: Period, today: LocalDate, nights: List<SleepNight>) {
    val shown = remember(nights, period, today) { nights.filter { period.contains(it.date, today) } }
    Section {
        PeriodTitle(period)
        if (shown.isEmpty()) {
            Text("Nessuna notte.")
            return@Section
        }
        val average = shown.sumOf { it.asleep } / shown.size
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Metric("Min", shortHours(shown.minOf { it.asleep }), Modifier.weight(1f))
            Metric("Media", shortHours(average), Modifier.weight(1f))
            Metric("Max", shortHours(shown.maxOf { it.asleep }), Modifier.weight(1f))
        }
        val bars = remember(shown) {
            shown.map {
                val hours = it.asleep / 3_600_000f
                PeriodBar(it.date, 0f, hours, null, "${shortDate(it.date)} · ${hoursMinutes(it.asleep)} di sonno")
            }
        }
        PeriodChart(
            period, today, bars,
            axis = 0..(ceil(bars.maxOf { it.high } / 2).toInt() * 2).coerceAtLeast(8) step 2,
            color = MaterialTheme.colorScheme.primary,
            description = "Ore di sonno, ${period.label.lowercase()}: media ${hoursMinutes(average)}",
            axisLabel = { "$it h" },
        )
        Text("Ogni notte è nel giorno del risveglio.", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun NightDetail(night: SleepNight) {
    Column(
        Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SleepChart(night)
        for (stage in listOf(SleepStage.DEEP, SleepStage.LIGHT, SleepStage.REM)) {
            val total = night.total(stage)
            // Non tutti gli orologi distinguono la fase REM.
            if (stage != SleepStage.REM || total > 0) {
                StageRow(stage.label, "${hoursMinutes(total)} · ${(total * 100.0 / night.asleep).roundToInt()}%")
            }
        }
        val awakenings = night.phases.count { it.stage == SleepStage.AWAKE }
        StageRow(SleepStage.AWAKE.label, if (awakenings == 0) "mai" else "${hoursMinutes(night.total(SleepStage.AWAKE))} · $awakenings ${if (awakenings == 1) "volta" else "volte"}")
        if (night.open) {
            Text(
                "Risveglio non ancora registrato: l'ultima fase non è contata.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Text("Fasi stimate dall'orologio. Percentuali sul tempo dormito.", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun StageRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label)
        Text(value, style = MaterialTheme.typography.titleMedium)
    }
}

private val LEFT = 72.dp
private val RIGHT = 16.dp

private fun PointerInputScope.phaseAt(night: SleepNight, x: Float): SleepPhase {
    val fraction = ((x - LEFT.toPx()) / (size.width - LEFT.toPx() - RIGHT.toPx())).coerceIn(0f, 1f)
    val time = night.start + ((night.end - night.start) * fraction.toDouble()).toLong()
    return night.phases.firstOrNull { time < it.end } ?: night.phases.last()
}

/** Una riga per fase: la posizione dice la fase, la lunghezza la durata. */
@Composable
private fun SleepChart(night: SleepNight) {
    var selected by remember(night) { mutableStateOf<SleepPhase?>(null) }
    val stages = SleepStage.entries.filter { it != SleepStage.REM || night.total(it) > 0 }
    val color = MaterialTheme.colorScheme.primary
    val dimmed = color.copy(alpha = 0.4f)
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val labelStyle = MaterialTheme.typography.labelMedium.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val measurer = rememberTextMeasurer()

    Text(
        selected?.let { "${it.stage.label} · ${shortTime(it.start)}–${shortTime(it.end)} · ${hoursMinutes(it.millis)}" }
            ?: "Tocca il grafico per leggere una fase",
        style = MaterialTheme.typography.bodyMedium,
    )
    Canvas(
        Modifier.fillMaxWidth().height((stages.size * 36 + 24).dp)
            .semantics { contentDescription = "Grafico delle fasi del sonno, dalle ${shortTime(night.start)} alle ${shortTime(night.end)}" }
            .pointerInput(night) { detectTapGestures { selected = phaseAt(night, it.x) } }
            .pointerInput(night) { detectHorizontalDragGestures { change, _ -> selected = phaseAt(night, change.position.x) } },
    ) {
        val left = LEFT.toPx()
        val right = size.width - RIGHT.toPx()
        val lane = 36.dp.toPx()
        val bar = 20.dp.toPx()
        fun x(time: Long) = left + (right - left) * ((time - night.start).toDouble() / (night.end - night.start)).toFloat()

        stages.forEachIndexed { i, stage ->
            val center = lane * i + lane / 2
            drawLine(gridColor, Offset(left, center), Offset(right, center), 1.dp.toPx())
            val text = measurer.measure(stage.label, labelStyle)
            drawText(text, topLeft = Offset(0f, center - text.size.height / 2))
        }
        for (phase in night.phases) {
            val center = lane * stages.indexOf(phase.stage) + lane / 2
            // Un risveglio di pochi minuti resta comunque visibile.
            val width = (x(phase.end) - x(phase.start)).coerceAtLeast(2.dp.toPx())
            drawRoundRect(
                if (selected == null || selected == phase) color else dimmed,
                Offset(x(phase.start), center - bar / 2), Size(width, bar), CornerRadius(2.dp.toPx()),
            )
        }
        val times = listOf(night.start, (night.start + night.end) / 2, night.end)
        for (time in times) {
            val text = measurer.measure(shortTime(time), labelStyle)
            val start = (x(time) - text.size.width / 2).coerceAtMost(size.width - text.size.width)
            drawText(text, topLeft = Offset(start, size.height - text.size.height))
        }
    }
}

private val SleepStage.label: String
    get() = when (this) {
        SleepStage.AWAKE -> "Sveglio"
        SleepStage.REM -> "REM"
        SleepStage.LIGHT -> "Leggero"
        SleepStage.DEEP -> "Profondo"
    }
