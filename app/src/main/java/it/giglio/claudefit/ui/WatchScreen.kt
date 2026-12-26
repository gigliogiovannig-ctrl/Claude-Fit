package it.giglio.claudefit.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.giglio.claudefit.ble.BlePermissions
import it.giglio.claudefit.ble.LinkState
import it.giglio.claudefit.ble.WATCH_NAME
import it.giglio.claudefit.domain.LinkItem
import it.giglio.claudefit.protocol.WatchCommand

private const val OFFICIAL_APP_HINT =
    "Se non si collega, chiudi o scollega l'app ufficiale dell'orologio: può tenere occupata la connessione."

@Composable
fun WatchScreen(model: MainViewModel, modifier: Modifier = Modifier) {
    val permissions by model.permissions.collectAsStateWithLifecycle()
    val hasDevice by model.hasDevice.collectAsStateWithLifecycle()
    var showLinks by rememberSaveable { mutableStateOf(false) }
    var diagnostics by rememberSaveable { mutableStateOf(false) }
    if (showLinks) {
        LinksScreen(model, onClose = { showLinks = false }, modifier = modifier)
        return
    }
    if (diagnostics) {
        BackHandler { diagnostics = false }
        DiagnosticsScreen(model, modifier, onClose = { diagnostics = false })
        return
    }
    ScreenColumn("Claude Fit", modifier) {
        when {
            !permissions -> PermissionSection(model)
            !hasDevice -> PickerSection(model)
            else -> {
                ConnectedContent(model)
                Section {
                    Text("Cosa collegare", style = MaterialTheme.typography.titleMedium)
                    Text("Scegli una per una le misure, le notifiche e l'audio da collegare all'orologio.")
                    Button(onClick = { showLinks = true }) { Text("Scegli") }
                }
            }
        }
        UpdateSection(model)
        TextButton(onClick = { diagnostics = true }) { Text("Diagnostica") }
    }
}

@Composable
private fun PermissionSection(model: MainViewModel) {
    val context = LocalContext.current
    var denied by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        model.onResume()
        denied = !BlePermissions.granted(context)
    }
    Section {
        Text("Serve il permesso Bluetooth", style = MaterialTheme.typography.titleMedium)
        Text("Claude Fit lo usa solo per trovare l'orologio e leggerne i dati. I dati restano sul telefono.")
        Button(onClick = { launcher.launch(BlePermissions.toRequest.toTypedArray()) }) { Text("Consenti") }
        if (denied) {
            Text("Permesso negato. Se la richiesta non compare più, attivalo dalle impostazioni dell'app.")
            OutlinedButton(onClick = {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
                )
            }) { Text("Apri impostazioni") }
        }
    }
}

@Composable
private fun PickerSection(model: MainViewModel) {
    val scan by model.scanner.state.collectAsStateWithLifecycle()
    var showAll by rememberSaveable { mutableStateOf(false) }
    val devices = scan.devices.filter { showAll || it.isWatch }
    Section {
        Text("Scegli il tuo orologio", style = MaterialTheme.typography.titleMedium)
        Text("Cerca \"$WATCH_NAME\" tra i dispositivi associati e quelli vicini.")
        Button(onClick = { model.scanner.start() }, enabled = !scan.scanning) {
            Text(if (scan.scanning) "Ricerca in corso…" else "Cerca")
        }
        if (scan.scanning) LinearProgressIndicator(Modifier.fillMaxWidth())
        scan.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        devices.forEach { device ->
            Column(Modifier.fillMaxWidth().clickable { model.choose(device.address) }.padding(vertical = 12.dp)) {
                Text(device.name, style = MaterialTheme.typography.titleMedium)
                // Ultime cifre dell'indirizzo: servono a distinguere dispositivi con lo stesso nome.
                Text(
                    (if (device.bonded) "Già associato" else "Nelle vicinanze") + " · …${device.address.takeLast(5)}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            HorizontalDivider()
        }
        if (devices.isEmpty() && !scan.scanning && scan.error == null) {
            Text("Nessun \"$WATCH_NAME\" in elenco: avvicina l'orologio e premi Cerca.")
        }
        TextButton(onClick = { showAll = !showAll }) {
            Text(if (showAll) "Mostra solo $WATCH_NAME" else "Mostra tutti i dispositivi")
        }
        Text(OFFICIAL_APP_HINT, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ConnectedContent(model: MainViewModel) {
    val state by model.client.state.collectAsStateWithLifecycle()
    val battery by model.client.battery.collectAsStateWithLifecycle()
    val activity by model.client.activity.collectAsStateWithLifecycle()
    val links by model.links.collectAsStateWithLifecycle()
    val connected = state == LinkState.Connected

    Section {
        Text(WATCH_NAME, style = MaterialTheme.typography.titleMedium)
        Text(stateText(state))
        if (state == LinkState.Connecting || state == LinkState.Preparing) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (state is LinkState.Reconnecting || state is LinkState.Failed) {
            Text(OFFICIAL_APP_HINT, style = MaterialTheme.typography.bodySmall)
        }
        if (LinkItem.BATTERY in links) Metric(if (connected) "Batteria" else "Batteria (ultimo valore)", battery?.let { "$it%" } ?: "–")
    }
    if (LinkItem.ACTIVITY in links) Section {
        Text("Attività", style = MaterialTheme.typography.titleMedium)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Metric("Passi", activity?.value?.steps?.toString() ?: "–", Modifier.weight(1f))
            Metric("Distanza", activity?.value?.distanceMeters?.let(::distance) ?: "–", Modifier.weight(1f))
            Metric("Calorie", activity?.value?.caloriesKcal?.let { "$it kcal" } ?: "–", Modifier.weight(1f))
        }
        Text(
            activity?.let { "Aggiornato alle ${time(it.timeMillis)}" } ?: "Nessun dato ricevuto",
            style = MaterialTheme.typography.bodySmall,
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(onClick = { model.client.refresh() }, enabled = connected) { Text("Aggiorna") }
        OutlinedButton(onClick = { model.findWatch() }, enabled = connected && WatchCommand.FIND_WATCH.enabled) {
            Text("Trova orologio")
        }
    }
    if (!WatchCommand.FIND_WATCH.enabled) {
        Text(
            "\"Trova orologio\" è disattivato finché il comando non è verificato.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
    TextButton(onClick = { model.forget() }) { Text("Cambia orologio") }
}

fun stateText(state: LinkState): String = when (state) {
    LinkState.Idle -> "Non connesso"
    LinkState.BluetoothOff -> "Bluetooth spento: attivalo per collegarti"
    LinkState.Connecting -> "Connessione in corso…"
    LinkState.Preparing -> "Lettura dei dati…"
    LinkState.Connected -> "Connesso"
    is LinkState.Reconnecting -> "${state.reason} Nuovo tentativo in corso."
    is LinkState.Failed -> state.reason
}
