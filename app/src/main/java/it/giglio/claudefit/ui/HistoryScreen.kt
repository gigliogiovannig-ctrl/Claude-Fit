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
import it.giglio.claudefit.domain.HeartSample
import kotlinx.coroutines.launch

@Composable
fun HistoryScreen(model: MainViewModel, modifier: Modifier = Modifier) {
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
        item { Text("Storico", style = MaterialTheme.typography.headlineMedium) }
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
