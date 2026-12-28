package it.giglio.claudefit.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.giglio.claudefit.ble.LinkState
import it.giglio.claudefit.data.HistoryReport
import it.giglio.claudefit.data.HistorySync
import it.giglio.claudefit.data.MeasureState
import it.giglio.claudefit.domain.DaySummary
import it.giglio.claudefit.domain.HealthChart
import it.giglio.claudefit.domain.HealthKind
import it.giglio.claudefit.domain.LinkItem
import it.giglio.claudefit.domain.Measurement
import it.giglio.claudefit.domain.Period
import it.giglio.claudefit.domain.PeriodStats
import kotlinx.coroutines.delay
import java.time.LocalDate

/** Misura immediata e, sotto, storico di oggi, della settimana e del mese. [footer] sta in fondo. */
@Composable
fun HealthScreen(
    model: MainViewModel,
    kind: HealthKind,
    modifier: Modifier = Modifier,
    footer: @Composable ColumnScope.() -> Unit = {},
) {
    val state by model.client.state.collectAsStateWithLifecycle()
    val sync by model.historySync.collectAsStateWithLifecycle()
    val measure by model.measuring.collectAsStateWithLifecycle()
    val links by model.links.collectAsStateWithLifecycle()
    val session by model.live.collectAsStateWithLifecycle()
    val today by model.today.collectAsStateWithLifecycle()
    val days by remember(kind) { model.healthDays(kind) }.collectAsStateWithLifecycle(null)
    val points by remember(kind, today) { model.healthDay(kind, today) }.collectAsStateWithLifecycle(null)

    HealthContent(
        kind, links, state, sync, measure, session != null, today, days, points,
        onMeasure = { model.measure(kind) },
        onCancel = { model.cancelMeasure() },
        onRefresh = { model.refreshHistory() },
        modifier = modifier,
        footer = footer,
    )
}

/** [days] e [points] sono null finché non sono stati letti dal database. */
@Composable
fun HealthContent(
    kind: HealthKind,
    links: Set<LinkItem>,
    state: LinkState,
    sync: HistorySync,
    measure: MeasureState?,
    sessionRunning: Boolean,
    today: LocalDate,
    days: List<DaySummary>?,
    points: List<Measurement>?,
    onMeasure: () -> Unit,
    onCancel: () -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    footer: @Composable ColumnScope.() -> Unit = {},
) {
    ScreenColumn(kind.label, modifier) {
        MeasureSection(kind, LinkItem.measure(kind) in links, state, sync, measure, sessionRunning, points?.lastOrNull(), onMeasure, onCancel)
        Section {
            Text("Oggi", style = MaterialTheme.typography.titleMedium)
            val summary = days?.firstOrNull { it.date == today }
            if (summary != null && !points.isNullOrEmpty()) {
                StatsRow(kind, PeriodStats(summary.min, summary.average, summary.max))
                DayChart(kind, points)
            } else if (days != null && points != null) {
                Text("Nessuna misura oggi.")
            }
        }
        for (period in Period.entries) PeriodSection(kind, period, today, days)
        if (days?.isEmpty() == true) {
            Text(
                "Per riempire lo storico da solo, attiva la misura automatica sull'orologio o nell'app ufficiale: " +
                    "Claude Fit copia qui i dati da solo.",
            )
        }
        SyncSection(kind.label.lowercase(), LinkItem.history(kind) in links, sync.answered[kind], state, sync, onRefresh, busy = measure?.running == true, detail = sync.reports[kind]?.let { automaticText(kind, it) })
        footer()
    }
}

@Composable
private fun MeasureSection(
    kind: HealthKind,
    allowed: Boolean,
    state: LinkState,
    sync: HistorySync,
    measure: MeasureState?,
    sessionRunning: Boolean,
    last: Measurement?,
    onMeasure: () -> Unit,
    onCancel: () -> Unit,
) {
    val mine = measure?.takeIf { it.kind == kind }
    Section {
        if (mine?.running == true) {
            if (!mine.automatic) KeepScreenOn()
            var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
            LaunchedEffect(mine.startedAt) {
                while (true) {
                    now = System.currentTimeMillis()
                    delay(1_000)
                }
            }
            Text(mine.live?.let(kind::format) ?: if (mine.automatic) "Misura automatica…" else "Misura in corso…", style = MaterialTheme.typography.displaySmall)
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text("${duration(now - mine.startedAt)} · tieni fermo il polso, può servire più di un minuto.")
            OutlinedButton(onClick = onCancel) { Text("Annulla") }
        } else {
            Text(last?.let { kind.format(it.value) } ?: "–", style = MaterialTheme.typography.displayMedium)
            Text(
                last?.let { "Ultima misura alle ${shortTime(it.timeMillis)}" } ?: "Nessuna misura oggi",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val blocked = when {
                !allowed -> "Disattivato in Orologio → Cosa collegare."
                state != LinkState.Connected -> stateText(state)
                sessionRunning -> "Sessione di battito in corso: terminala per misurare."
                measure?.running == true -> "Misura di ${measure.kind.label.lowercase()} in corso."
                sync.running -> "Lettura dello storico in corso…"
                else -> null
            }
            Button(onClick = onMeasure, enabled = blocked == null) { Text("Misura ora") }
            if (blocked != null) Text(blocked, style = MaterialTheme.typography.bodySmall)
            else mine?.error?.takeUnless { mine.automatic }?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
        if (kind == HealthKind.STRESS) {
            Text("Indice da 1 a 100 stimato dall'orologio.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** A schermo spento Android può sospendere l'app prima che arrivi il risultato. */
@Composable
private fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}

@Composable
private fun PeriodSection(kind: HealthKind, period: Period, today: LocalDate, days: List<DaySummary>?) {
    val shown = remember(days, period, today) { days?.filter { period.contains(it.date, today) } }
    Section {
        PeriodTitle(period)
        val stats = shown?.let(PeriodStats::of)
        if (stats != null) {
            StatsRow(kind, stats)
            PeriodChart(
                period, today,
                bars = remember(shown) {
                    shown.map {
                        PeriodBar(
                            it.date, it.min.toFloat(), it.max.toFloat(), it.average.toFloat(),
                            "${shortDate(it.date)} · media ${kind.format(it.average)} (${it.min}–${it.max})",
                        )
                    }
                },
                axis = HealthChart.axis(kind, stats.min, stats.max),
                color = kind.color,
                description = "${kind.label}, ${period.label.lowercase()}: da ${kind.format(stats.min)} a ${kind.format(stats.max)}, media ${kind.format(stats.average)}",
            )
            Text("Punto: media del giorno. Barra: dal minimo al massimo.", style = MaterialTheme.typography.bodySmall)
        } else if (shown != null) {
            Text("Nessuna misura.")
        }
    }
}

@Composable
internal fun PeriodTitle(period: Period) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(period.label, style = MaterialTheme.typography.titleMedium)
        Text(
            "ultimi ${period.days} giorni",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun StatsRow(kind: HealthKind, stats: PeriodStats) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Metric("Min", kind.format(stats.min), Modifier.weight(1f))
        Metric("Media", kind.format(stats.average), Modifier.weight(1f))
        Metric("Max", kind.format(stats.max), Modifier.weight(1f))
    }
}

@Composable
internal fun SyncSection(
    what: String,
    enabled: Boolean,
    answered: Boolean?,
    state: LinkState,
    sync: HistorySync,
    onRefresh: () -> Unit,
    busy: Boolean,
    detail: String? = null,
) {
    val connected = state == LinkState.Connected
    if (!enabled) {
        Section { Text("Storico disattivato in Orologio → Cosa collegare. I dati già salvati restano qui.") }
        return
    }
    Section {
        when {
            sync.running -> {
                Text("Lettura dello storico dall'orologio…")
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            sync.error != null -> Text("Lettura interrotta: ${sync.error}", color = MaterialTheme.colorScheme.error)
            answered == false ->
                Text("L'orologio non ha risposto alla richiesta di $what: forse questo modello non la salva.")
            sync.finishedAt != null -> {
                Text("Storico letto dall'orologio alle ${time(sync.finishedAt)}")
                if (detail != null) Text(detail)
            }
            else -> Text(if (connected) "Storico non ancora letto." else stateText(state))
        }
        OutlinedButton(onClick = onRefresh, enabled = connected && !sync.running && !busy) { Text("Aggiorna storico") }
    }
}

/** Spiega perché i valori automatici ci sono o mancano. */
internal fun automaticText(kind: HealthKind, report: HistoryReport): String = when {
    report.values > 0 -> "Valori automatici letti: ${report.values}."
    report.unreadable -> "L'orologio ha risposto in un formato che l'app non conosce: invia la Diagnostica per farlo aggiungere."
    kind == HealthKind.OXYGEN && !report.answered && report.automatic != true ->
        "L'orologio non registra la saturazione da solo: qui ci sono le misure singole e quelle automatiche di Claude Fit."
    report.automatic == false ->
        "Sull'orologio la misura automatica è spenta: ci sono solo le misure singole. Attivala dall'orologio o dall'app ufficiale."
    report.automatic == true && report.answered -> "Misura automatica attiva, ma l'orologio non ha ancora valori salvati."
    report.answered -> "L'orologio non ha valori automatici salvati: forse la misura automatica è spenta."
    else -> "L'orologio non ha risposto alla richiesta dei valori automatici" +
        if (report.automatic == true) ", anche se la misura automatica è attiva." else "."
}

val HealthKind.color
    @Composable get() = if (this == HealthKind.HEART_RATE) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary

val Period.label: String
    get() = when (this) {
        Period.WEEK -> "Settimana"
        Period.MONTH -> "Mese"
    }

val HealthKind.label: String
    get() = when (this) {
        HealthKind.HEART_RATE -> "Battito"
        HealthKind.OXYGEN -> "Saturazione"
        HealthKind.STRESS -> "Stress"
    }

fun HealthKind.format(value: Int): String = when (this) {
    HealthKind.HEART_RATE -> "$value bpm"
    HealthKind.OXYGEN -> "$value%"
    HealthKind.STRESS -> "$value"
}
