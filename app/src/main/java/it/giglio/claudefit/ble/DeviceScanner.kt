package it.giglio.claudefit.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.location.LocationManager
import android.os.Build
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

const val WATCH_NAME = "P5"

data class FoundDevice(val address: String, val name: String, val bonded: Boolean) {
    val isWatch: Boolean get() = name.trim().equals(WATCH_NAME, ignoreCase = true)
}

data class ScanState(val scanning: Boolean = false, val devices: List<FoundDevice> = emptyList(), val error: String? = null)

/** Elenca gli orologi già associati e quelli trovati con la scansione BLE. */
@SuppressLint("MissingPermission") // I permessi sono controllati in start().
class DeviceScanner(private val context: Context, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow(ScanState())
    val state: StateFlow<ScanState> = _state.asStateFlow()
    private var job: Job? = null

    fun start() {
        job?.cancel()
        if (!BlePermissions.granted(context)) {
            _state.value = ScanState(error = "Permessi Bluetooth mancanti.")
            return
        }
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null || !adapter.isEnabled) {
            _state.value = ScanState(error = "Il Bluetooth è spento: attivalo e riprova.")
            return
        }
        val bonded = adapter.bondedDevices.orEmpty()
            // L'orologio può avere anche un profilo audio classico con lo stesso nome: qui serve il BLE.
            .filter { it.type != BluetoothDevice.DEVICE_TYPE_CLASSIC }
            .mapNotNull { d -> d.name?.let { FoundDevice(d.address, it, bonded = true) } }
        _state.value = ScanState(scanning = true, devices = sort(bonded))

        val scanner = adapter.bluetoothLeScanner
        if (scanner == null) {
            _state.update { it.copy(scanning = false, error = "Scansione non disponibile.") }
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            val location = context.getSystemService(LocationManager::class.java)
            if (location != null && !LocationManagerCompat.isLocationEnabled(location)) {
                _state.update { it.copy(error = "Su questa versione di Android attiva la Posizione per trovare nuovi dispositivi.") }
            }
        }
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val name = result.scanRecord?.deviceName ?: result.device.name ?: return
                val found = FoundDevice(result.device.address, name, bonded = false)
                _state.update { s ->
                    if (s.devices.any { it.address == found.address }) s else s.copy(devices = sort(s.devices + found))
                }
            }

            override fun onScanFailed(errorCode: Int) {
                _state.update { it.copy(scanning = false, error = "Scansione non riuscita (codice $errorCode). Riprova tra poco.") }
            }
        }
        job = scope.launch {
            try {
                scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), callback)
                delay(15_000)
            } finally {
                // Se il Bluetooth si spegne durante la scansione, stopScan può lanciare.
                runCatching { scanner.stopScan(callback) }
                _state.update { it.copy(scanning = false) }
            }
        }
    }

    fun stop() {
        job?.cancel()
    }

    private fun sort(devices: List<FoundDevice>) =
        devices.sortedWith(compareByDescending<FoundDevice> { it.isWatch }.thenByDescending { it.bonded }.thenBy { it.name })
}
