package it.giglio.claudefit.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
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
import it.giglio.claudefit.ble.LinkState
import it.giglio.claudefit.data.SessionEntity
import it.giglio.claudefit.domain.HealthKind
import it.giglio.claudefit.domain.HeartSample
import it.giglio.claudefit.domain.HeartStats
import it.giglio.claudefit.domain.LinkItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val STALE_MILLIS = 8_000L
private const val LIVE_WINDOW_MILLIS = 5 * 60_000L

/** Battito: come le altre sezioni, con in fondo le sessioni registrate in continuo. */
@Composable
fun HeartScreen(model: MainViewModel, modifier: Modifier = Modifier) {
    val live by model.live.collectAsStateWithLifecycle()
    var sessions by rememberSaveable { mutableStateOf(false) }
    if (sessions) {
        BackHandler { sessions = false }
        SessionsScreen(model, modifier, onClose = { sessions = false })
        return
    }
    HealthScreen(model, HealthKind.HEART_RATE, modifier) {
        Section {
            Text("Sessioni", style = MaterialTheme.typography.titleMedium)
            Text(
                if (live != null) "Registrazione in corso."
                else "Registra il battito in continuo, per esempio durante un allenamento.",
            )
            OutlinedButton(onClick = { sessions = true }) { Text("Apri sessioni") }
        }
    }
}

@Composable
private fun SessionsScreen(model: MainViewModel, modifier: Modifier, onClose: () -> Unit) {
    val sessions by model.sessions.collectAsStateWithLifecycle()
    var selectedId by rememberSaveable { mutableStateOf<Long?>(null) }
    val selected = sessions?.firstOrNull { it.id == selectedId }
    if (selected != null) {
        BackHandler { selectedId = null }
        SessionDetail(model, selected, modifier, onClose = { selectedId = null })
        return
    }
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { TextButton(onClick = onClose) { Text("Torna a Battito") } }
        item { Text("Sessioni", style = MaterialTheme.typography.headlineMedium) }
        item { LiveSession(model) }
        if (sessions?.isEmpty() == true) item { Text("Le sessioni di battito salvate compariranno qui.") }
        items(sessions.orEmpty(), key = { it.id }) { session ->
            Card(Modifier.fillMaxWidth().clickable { selectedId = session.id }) {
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
private fun LiveSession(model: MainViewModel) {
    val state by model.client.state.collectAsStateWithLifecycle()
    val live by model.live.collectAsStateWithLifecycle()
    val links by model.links.collectAsStateWithLifecycle()
    val allowed = LinkItem.LIVE_HEART in links
    val connected = state == LinkState.Connected

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        val session = live
        if (session == null) {
            Section {
                Text("La misura è attiva solo durante la sessione, per risparmiare la batteria dell'orologio.")
                Button(onClick = { model.startSession() }, enabled = connected && allowed) { Text("Avvia sessione") }
                if (!allowed) Text("Disattivato in Orologio → Cosa collegare.", style = MaterialTheme.typography.bodySmall)
                else if (!connected) Text(stateText(state), style = MaterialTheme.typography.bodySmall)
            }
        } else {
            var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
            LaunchedEffect(session.id) {
                while (true) {
                    now = System.currentTimeMillis()
                    delay(1_000)
                }
            }
            val last = session.samples.lastOrNull()
            val problem = when {
                !connected -> stateText(state)
                last == null -> "In attesa del primo valore…"
                now - last.timeMillis > STALE_MILLIS -> "Nessun dato da qualche secondo: controlla l'orologio."
                !last.isValid -> "Contatto assente: stringi o sistema l'orologio al polso."
                else -> null
            }
            Section {
                Text(
                    if (problem == null && last != null) "${last.bpm} bpm" else "– bpm",
                    style = MaterialTheme.typography.displayMedium,
                )
                Text(problem ?: "Contatto regolare", color = if (problem == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
                Text("Durata ${duration(now - session.startedAt)}")
                Button(onClick = { model.stopSession() }) { Text("Termina e salva") }
            }
            StatsRow(session.stats)
            val recent = remember(session.samples) {
                val end = session.samples.lastOrNull()?.timeMillis ?: 0
                session.samples.filter { it.timeMillis >= end - LIVE_WINDOW_MILLIS }
            }
            if (recent.isNotEmpty()) {
                Section {
                    Text("Ultimi 5 minuti", style = MaterialTheme.typography.titleMedium)
                    HeartChart(recent, session.startedAt)
                }
            }
        }
    }
}

@Composable
private fun StatsRow(stats: HeartStats?) {
    Section {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Metric("Min", stats?.min?.toString() ?: "–", Modifier.weight(1f))
            Metric("Media", stats?.average?.toString() ?: "–", Modifier.weight(1f))
            Metric("Max", stats?.max?.toString() ?: "–", Modifier.weight(1f))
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
        TextButton(onClick = onClose) { Text("Torna alle sessioni") }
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
