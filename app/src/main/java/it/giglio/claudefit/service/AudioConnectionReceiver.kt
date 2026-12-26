package it.giglio.claudefit.service

import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothHeadset
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import it.giglio.claudefit.ClaudeFitApp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Android lo avvia anche ad app chiusa quando l'audio Bluetooth si collega. */
class AudioConnectionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED &&
            intent.action != BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED
        ) return
        val app = context.applicationContext as ClaudeFitApp
        val pending = goAsync()
        app.audio.check()
        app.scope.launch {
            // I servizi audio rispondono in modo asincrono: tiene vivo il processo finché hanno finito.
            delay(6_000)
            pending.finish()
        }
    }
}
