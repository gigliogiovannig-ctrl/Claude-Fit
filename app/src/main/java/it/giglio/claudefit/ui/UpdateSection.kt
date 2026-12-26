package it.giglio.claudefit.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.giglio.claudefit.BuildConfig
import it.giglio.claudefit.update.UpdateState

@Composable
fun UpdateSection(model: MainViewModel) {
    val state by model.update.collectAsStateWithLifecycle()
    val busy = state is UpdateState.Checking || state is UpdateState.Downloading
    Section {
        Text("Aggiornamenti", style = MaterialTheme.typography.titleMedium)
        Text("Versione installata: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        when (val s = state) {
            UpdateState.Idle -> Unit
            UpdateState.Checking -> {
                Text("Ricerca aggiornamenti…")
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            is UpdateState.Downloading -> {
                Text("Download della versione ${s.version.label}: ${s.percent}%")
                LinearProgressIndicator(progress = { s.percent / 100f }, modifier = Modifier.fillMaxWidth())
            }
            UpdateState.UpToDate -> Text("Hai già l'ultima versione.")
            is UpdateState.Ready -> Text("Versione ${s.version.label} pronta: conferma l'installazione.")
            is UpdateState.Failed -> Text(s.reason, color = MaterialTheme.colorScheme.error)
        }
        Button(onClick = { model.updateApp() }, enabled = !busy) {
            Text(if (state is UpdateState.Ready) "Installa" else "Aggiorna app")
        }
        Text(
            "L'app si collega a Internet solo quando premi questo tasto.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
