package it.giglio.claudefit.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.giglio.claudefit.BuildConfig
import it.giglio.claudefit.ble.DeviceInfo
import it.giglio.claudefit.ble.LogEntry
import it.giglio.claudefit.ble.ServiceInfo
import it.giglio.claudefit.data.HistorySync
import it.giglio.claudefit.domain.HealthKind

@Composable
fun DiagnosticsScreen(model: MainViewModel, modifier: Modifier = Modifier, onClose: () -> Unit) {
    val context = LocalContext.current
    val state by model.client.state.collectAsStateWithLifecycle()
    val info by model.client.info.collectAsStateWithLifecycle()
    val services by model.client.services.collectAsStateWithLifecycle()
    val entries by model.client.log.entries.collectAsStateWithLifecycle()
    val sync by model.historySync.collectAsStateWithLifecycle()
    fun currentReport() = buildReport(stateText(state), info, historyText(sync), services, entries)

    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item { TextButton(onClick = onClose) { Text("Torna a Orologio") } }
        item { Text("Diagnostica", style = MaterialTheme.typography.headlineMedium) }
        item { Text(stateText(state)) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    context.getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("Diagnostica Claude Fit", currentReport()))
                }) { Text("Copia") }
                OutlinedButton(onClick = { share(context, currentReport()) }) { Text("Condividi") }
                TextButton(onClick = { model.client.log.clear() }) { Text("Svuota") }
            }
        }
        item {
            Section {
                Text("Servizi trovati", style = MaterialTheme.typography.titleMedium)
                Text(
                    services.takeIf { it.isNotEmpty() }?.let(::servicesText) ?: "Connetti l'orologio per vederli.",
                    style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
                )
            }
        }
        item { Text("Pacchetti FEE1 / FEE3", style = MaterialTheme.typography.titleMedium) }
        if (entries.isEmpty()) item { Text("Nessun pacchetto ricevuto.") }
        items(entries.asReversed(), key = { it.id }) {
            Text(line(it), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
        }
        item {
            Section {
                Text("Informazioni", style = MaterialTheme.typography.titleMedium)
                Text("Claude Fit ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                Text("Non è un dispositivo medico: i valori sono indicativi e non servono per diagnosi o cure.")
                Text("I dati restano sul telefono. L'app usa Internet solo per aggiornarsi, quando premi \"Aggiorna app\".")
            }
        }
    }
}

private fun line(e: LogEntry) = "${time(e.timeMillis)} ${e.source}: ${e.text}"

private fun servicesText(services: List<ServiceInfo>) = services.joinToString("\n") { s ->
    (listOf(s.uuid) + s.characteristics.map { "  ${it.uuid}  ${it.properties}" }).joinToString("\n")
}

private fun historyText(sync: HistorySync) = sync.error
    ?: sync.finishedAt?.let {
        val answers = HealthKind.entries.map { it.label to sync.answered[it] } + ("Sonno" to sync.sleepAnswered)
        (listOf(answers.joinToString { (label, ok) -> "$label ${when (ok) { true -> "sì"; false -> "no"; null -> "non richiesto" }}" }) +
            sync.reports.map { (kind, report) -> "${kind.label}: ${automaticText(kind, report)}" }).joinToString("\n")
    }
    ?: "non ancora letto"

private fun buildReport(state: String, info: DeviceInfo?, history: String, services: List<ServiceInfo>, entries: List<LogEntry>) = buildString {
    appendLine("Claude Fit ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
    appendLine("Stato: $state")
    info?.let { appendLine("Orologio: ${it.manufacturer} · software ${it.software} · firmware ${it.firmware}") }
    appendLine("Risposte storico: $history")
    appendLine("\nServizi:\n${servicesText(services)}")
    appendLine("\nLog:")
    entries.forEach { appendLine(line(it)) }
}

private fun share(context: Context, text: String) {
    val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(intent, "Condividi diagnostica"))
}
