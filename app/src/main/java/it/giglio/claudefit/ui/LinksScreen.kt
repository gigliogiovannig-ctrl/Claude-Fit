package it.giglio.claudefit.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.giglio.claudefit.ble.AudioState
import it.giglio.claudefit.domain.LinkGroup
import it.giglio.claudefit.domain.LinkItem
import it.giglio.claudefit.service.WatchNotificationService

@Composable
fun LinksScreen(model: MainViewModel, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val enabled by model.links.collectAsStateWithLifecycle()
    val audio by model.audio.collectAsStateWithLifecycle()
    val notificationAccess by model.notificationAccess.collectAsStateWithLifecycle()
    BackHandler(onBack = onClose)
    LinksContent(
        enabled, audio, notificationAccess,
        onChange = model::setLink,
        onNotificationAccess = { openNotificationAccess(context) },
        onAppInfo = {
            open(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
        },
        onBluetoothSettings = { open(context, Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) },
        onClose = onClose,
        modifier = modifier,
    )
}

@Composable
fun LinksContent(
    enabled: Set<LinkItem>,
    audio: AudioState,
    notificationAccess: Boolean,
    onChange: (LinkItem, Boolean) -> Unit,
    onNotificationAccess: () -> Unit,
    onAppInfo: () -> Unit,
    onBluetoothSettings: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ScreenColumn("Cosa collegare", modifier) {
        TextButton(onClick = onClose) { Text("Torna all'orologio") }
        LinkGroup.entries.forEach { group ->
            val items = LinkItem.of(group)
            Section {
                Text(group.label, style = MaterialTheme.typography.titleMedium)
                if (group == LinkGroup.NOTIFICATIONS && !notificationAccess && items.any { it in enabled }) {
                    NotificationAccess(onNotificationAccess, onAppInfo)
                }
                items.forEach { item -> LinkRow(item, item in enabled, audio) { onChange(item, it) } }
                if (group == LinkGroup.NOTIFICATIONS) {
                    Text(
                        "Le notifiche silenziose e quelle bloccate da \"Non disturbare\" non vengono inviate. " +
                            "Se l'app ufficiale le invia già, disattivale lì per non riceverle doppie.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (group == LinkGroup.AUDIO) {
                    Text(
                        "Se spento, l'app scollega l'audio dall'orologio appena si collega: misure e notifiche continuano. " +
                            "L'audio delle chiamate, una volta riacceso, torna al collegamento successivo.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedButton(onClick = onBluetoothSettings) { Text("Impostazioni Bluetooth") }
                }
            }
        }
    }
}

@Composable
private fun LinkRow(item: LinkItem, on: Boolean, audio: AudioState, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(on, role = Role.Switch, onValueChange = onChange),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(item.label)
            item.note?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (item.group == LinkGroup.AUDIO) {
                val problem = audio.problems[item]
                Text(
                    problem ?: if (item in audio.connected) "Ora collegato all'orologio" else "Ora non collegato all'orologio",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (problem != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        // Il tocco è gestito da tutta la riga.
        Switch(checked = on, onCheckedChange = null)
    }
}

@Composable
private fun NotificationAccess(onAllow: () -> Unit, onAppInfo: () -> Unit) {
    Text(
        "Per inviarle all'orologio, consenti a Claude Fit di leggere le notifiche.",
        color = MaterialTheme.colorScheme.error,
    )
    Button(onClick = onAllow) { Text("Consenti accesso") }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Text(
            "Se Android lo blocca: Info app → menu ⋮ → \"Consenti impostazioni con limitazioni\", poi riprova.",
            style = MaterialTheme.typography.bodySmall,
        )
        TextButton(onClick = onAppInfo) { Text("Apri Info app") }
    }
}

private fun openNotificationAccess(context: Context) {
    val list = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
        open(context, list)
        return
    }
    val detail = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
        Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
        WatchNotificationService.component(context).flattenToString(),
    )
    if (!open(context, detail)) open(context, list)
}

private fun open(context: Context, intent: Intent): Boolean = try {
    context.startActivity(intent)
    true
} catch (e: ActivityNotFoundException) {
    false
} catch (e: SecurityException) {
    false
}
