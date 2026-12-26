package it.giglio.claudefit.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.giglio.claudefit.ble.LinkState
import it.giglio.claudefit.domain.HeartStats
import it.giglio.claudefit.domain.LinkItem
import kotlinx.coroutines.delay

private const val STALE_MILLIS = 8_000L
private const val LIVE_WINDOW_MILLIS = 5 * 60_000L

@Composable
fun HeartScreen(model: MainViewModel, modifier: Modifier = Modifier) {
    val state by model.client.state.collectAsStateWithLifecycle()
    val live by model.live.collectAsStateWithLifecycle()
    val links by model.links.collectAsStateWithLifecycle()
    val allowed = LinkItem.LIVE_HEART in links
    val connected = state == LinkState.Connected

    ScreenColumn("Battito live", modifier) {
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
fun StatsRow(stats: HeartStats?) {
    Section {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Metric("Min", stats?.min?.toString() ?: "–", Modifier.weight(1f))
            Metric("Media", stats?.average?.toString() ?: "–", Modifier.weight(1f))
            Metric("Max", stats?.max?.toString() ?: "–", Modifier.weight(1f))
        }
    }
}
