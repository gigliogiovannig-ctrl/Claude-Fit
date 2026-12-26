package it.giglio.claudefit.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.giglio.claudefit.ble.LinkState
import it.giglio.claudefit.data.HistorySync
import it.giglio.claudefit.domain.DaySummary
import it.giglio.claudefit.domain.HealthKind
import it.giglio.claudefit.domain.LinkItem
import it.giglio.claudefit.domain.Measurement
import kotlinx.coroutines.flow.flowOf
import java.time.LocalDate

@Composable
fun HealthHistoryList(model: MainViewModel, kind: HealthKind, modifier: Modifier = Modifier) {
    val state by model.client.state.collectAsStateWithLifecycle()
    val sync by model.historySync.collectAsStateWithLifecycle()
    val links by model.links.collectAsStateWithLifecycle()
    val days by remember(kind) { model.healthDays(kind) }.collectAsStateWithLifecycle(null)
    var chosenDay by rememberSaveable(kind) { mutableStateOf<Long?>(null) }
    val day = days?.let { list -> list.firstOrNull { it.date.toEpochDay() == chosenDay } ?: list.firstOrNull() }
    val points by remember(kind, day?.date) { day?.let { model.healthDay(kind, it.date) } ?: flowOf(emptyList()) }
        .collectAsStateWithLifecycle(emptyList())

    HealthHistoryContent(
        kind, LinkItem.history(kind) in links, state, sync, days, day, points,
        onRefresh = { model.refreshHistory() },
        onDay = { chosenDay = it.toEpochDay() },
        modifier = modifier,
    )
}

@Composable
fun HealthHistoryContent(
    kind: HealthKind,
    enabled: Boolean,
    state: LinkState,
    sync: HistorySync,
    days: List<DaySummary>?,
    day: DaySummary?,
    points: List<Measurement>,
    onRefresh: () -> Unit,
    onDay: (LocalDate) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (day != null) item {
            Section {
                Text(longDate(day.date), style = MaterialTheme.typography.titleMedium)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Metric("Min", kind.format(day.min), Modifier.weight(1f))
                    Metric("Media", kind.format(day.average), Modifier.weight(1f))
                    Metric("Max", kind.format(day.max), Modifier.weight(1f))
                }
                DayChart(kind, points)
                if (kind == HealthKind.STRESS) {
                    Text("Indice da 1 a 100 stimato dall'orologio.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (days?.isEmpty() == true) item {
            Text(
                "Nessuna misura di ${kind.label.lowercase()}. Attiva la misura automatica sull'orologio o nell'app ufficiale: " +
                    "l'orologio conserva gli ultimi due giorni e Claude Fit li copia qui a ogni collegamento.",
            )
        }
        item { SyncSection(kind.label.lowercase(), enabled, sync.answered[kind], state, sync, onRefresh) }
        if (days.orEmpty().size > 1) item { Text("Giorni", style = MaterialTheme.typography.titleMedium) }
        if (days.orEmpty().size > 1) items(days.orEmpty(), key = { it.date.toEpochDay() }) { item ->
            Card(
                Modifier.fillMaxWidth().clickable { onDay(item.date) },
                border = if (item.date == day?.date) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text(longDate(item.date), style = MaterialTheme.typography.titleMedium)
                    Text(
                        "media ${kind.format(item.average)} (${item.min}–${item.max})",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
internal fun SyncSection(what: String, enabled: Boolean, answered: Boolean?, state: LinkState, sync: HistorySync, onRefresh: () -> Unit) {
    val connected = state == LinkState.Connected
    if (!enabled) {
        Section { Text("Lettura disattivata in Orologio → Cosa collegare. I dati già salvati restano qui.") }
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
            sync.finishedAt != null -> Text("Letto dall'orologio alle ${time(sync.finishedAt)}")
            else -> Text(if (connected) "Storico non ancora letto." else stateText(state))
        }
        Button(onClick = onRefresh, enabled = connected && !sync.running) { Text("Leggi dall'orologio") }
    }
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
