package it.giglio.claudefit.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.giglio.claudefit.data.SessionEntity
import it.giglio.claudefit.domain.HealthKind
import it.giglio.claudefit.domain.HeartSample
import kotlinx.coroutines.launch

@Composable
fun HistoryScreen(model: MainViewModel, modifier: Modifier = Modifier) {
    val sessions by model.sessions.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(HistoryTab.HEART_RATE) }
    var selectedId by rememberSaveable { mutableStateOf<Long?>(null) }
    val selected = sessions?.firstOrNull { it.id == selectedId }
    if (selected != null) {
        BackHandler { selectedId = null }
        SessionDetail(model, selected, modifier, onClose = { selectedId = null })
        return
    }
    Column(modifier.fillMaxSize()) {
        Text(
            "Storico",
            Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp),
            style = MaterialTheme.typography.headlineMedium,
        )
        HistoryTabs(tab, onSelect = { tab = it })
        val kind = tab.kind
        when {
            kind != null -> HealthHistoryList(model, kind)
            tab == HistoryTab.SLEEP -> SleepList(model)
            else -> SessionList(sessions, onOpen = { selectedId = it })
        }
    }
}

/** [kind] è null per il sonno e per le sessioni registrate dall'app. */
enum class HistoryTab(val label: String, val kind: HealthKind?) {
    HEART_RATE("Battito", HealthKind.HEART_RATE),
    OXYGEN("Saturazione", HealthKind.OXYGEN),
    STRESS("Stress", HealthKind.STRESS),
    SLEEP("Sonno", null),
    SESSIONS("Sessioni", null),
}

@Composable
fun HistoryTabs(selected: HistoryTab, onSelect: (HistoryTab) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        HistoryTab.entries.forEach { item ->
            FilterChip(selected = item == selected, onClick = { onSelect(item) }, label = { Text(item.label) })
        }
    }
}

@Composable
private fun SessionList(sessions: List<SessionEntity>?, onOpen: (Long) -> Unit) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (sessions?.isEmpty() == true) item { Text("Le sessioni di battito salvate compariranno qui.") }
        items(sessions.orEmpty(), key = { it.id }) { session ->
            Card(Modifier.fillMaxWidth().clickable { onOpen(session.id) }) {
                Column(Modifier.padding(16.dp)) {
                    Text(dateTime(session.startedAt), style = MaterialTheme.typography.titleMedium)
                    val length = duration((session.endedAt ?: session.startedAt) - session.startedAt)
                    val stats = session.avgBpm?.let { "media $it bpm (${session.minBpm}–${session.maxBpm})" } ?: "nessun battito valido"
                    Text("$length · $stats", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun SessionDetail(model: MainViewModel, session: SessionEntity, modifier: Modifier, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf(false) }
    val samples by produceState<List<HeartSample>?>(null, session.id) { value = model.samples(session.id) }

    ScreenColumn(dateTime(session.startedAt), modifier) {
        TextButton(onClick = onClose) { Text("Torna allo storico") }
        Section {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Metric("Durata", duration((session.endedAt ?: session.startedAt) - session.startedAt), Modifier.weight(1f))
                Metric("Min", session.minBpm?.toString() ?: "–", Modifier.weight(1f))
                Metric("Media", session.avgBpm?.toString() ?: "–", Modifier.weight(1f))
                Metric("Max", session.maxBpm?.toString() ?: "–", Modifier.weight(1f))
            }
        }
        samples?.takeIf { it.isNotEmpty() }?.let { Section { HeartChart(it, session.startedAt) } }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = {
                scope.launch {
                    model.exportCsv(session)?.let { context.startActivity(Intent.createChooser(it, "Esporta CSV")) }
                }
            }) { Text("Esporta CSV") }
            OutlinedButton(onClick = { confirm = true }) { Text("Elimina") }
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Eliminare la sessione?") },
            text = { Text("I dati verranno cancellati dal telefono e non si potranno recuperare.") },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    model.delete(session.id)
                    onClose()
                }) { Text("Elimina") }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Annulla") } },
        )
    }
}
