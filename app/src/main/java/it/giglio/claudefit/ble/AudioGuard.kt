package it.giglio.claudefit.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.SystemClock
import it.giglio.claudefit.data.DevicePrefs
import it.giglio.claudefit.data.LinkPrefs
import it.giglio.claudefit.domain.LinkItem
import it.giglio.claudefit.domain.RetryLimit
import it.giglio.claudefit.domain.WatchAudio
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** [connected]: voci audio collegate in questo momento all'orologio. */
data class AudioState(val connected: Set<LinkItem> = emptySet(), val problems: Map<LinkItem, String> = emptyMap())

/**
 * Stacca dall'orologio i profili audio Bluetooth deselezionati, ogni volta che si collegano.
 * L'audio usa il Bluetooth classico: il collegamento BLE di misure e notifiche non viene toccato.
 *
 * Android non offre alle app un modo per vietare un profilo in modo permanente (serve un permesso
 * di sistema): si può solo scollegarlo, con un metodo non presente nell'SDK ma consentito.
 */
@SuppressLint("MissingPermission") // I permessi sono controllati in check().
class AudioGuard(
    private val context: Context,
    private val scope: CoroutineScope,
    private val prefs: DevicePrefs,
    private val links: LinkPrefs,
) {
    private class Profile(val id: Int) {
        @Volatile var proxy: BluetoothProfile? = null
        @Volatile var requested = false
        val limit = RetryLimit(max = 5, windowMillis = 10 * 60_000L)
        var verification: Job? = null
    }

    private val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
    private val profiles = mapOf(
        LinkItem.MEDIA_AUDIO to Profile(BluetoothProfile.A2DP),
        LinkItem.CALL_AUDIO to Profile(BluetoothProfile.HEADSET),
    )
    private val _state = MutableStateFlow(AudioState())
    val state: StateFlow<AudioState> = _state.asStateFlow()

    init {
        scope.launch {
            var previous = links.enabled.value
            links.enabled.drop(1).collect { now ->
                for ((item, profile) in profiles) {
                    if ((item in now) == (item in previous)) continue
                    synchronized(profile) { profile.limit.reset() }
                    setProblem(item, null)
                    if (item == LinkItem.MEDIA_AUDIO && item in now) reconnectMedia(profile)
                }
                previous = now
                check()
            }
        }
    }

    /** Da chiamare quando cambia qualcosa: collegamento audio, scelte, permessi, app in primo piano. */
    fun check() {
        if (adapter == null || !BlePermissions.granted(context)) return
        for ((item, profile) in profiles) {
            if (profile.proxy != null) {
                apply(item, profile)
            } else if (!profile.requested) {
                profile.requested = adapter.getProfileProxy(context, listener(item, profile), profile.id)
            }
        }
    }

    private fun listener(item: LinkItem, profile: Profile) = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(id: Int, proxy: BluetoothProfile) {
            profile.proxy = proxy
            apply(item, profile)
        }

        // Android richiama onServiceConnected da solo quando il Bluetooth si riaccende.
        override fun onServiceDisconnected(id: Int) {
            profile.proxy = null
            _state.update { it.copy(connected = it.connected - item) }
        }
    }

    private fun apply(item: LinkItem, profile: Profile) {
        val connected = connectedWatch(profile)
        _state.update { it.copy(connected = if (connected.isEmpty()) it.connected - item else it.connected + item) }
        if (connected.isEmpty() || links.isOn(item)) return
        synchronized(profile) {
            if (profile.verification?.isActive == true) return
            if (!profile.limit.allow(SystemClock.elapsedRealtime())) {
                setProblem(item, "L'orologio continua a ricollegarlo: disattivalo dalle impostazioni Bluetooth.")
                return
            }
            connected.forEach { call(profile, "disconnect", it) }
            profile.verification = scope.launch {
                delay(VERIFY_MILLIS)
                val left = connectedWatch(profile).isNotEmpty()
                _state.update { it.copy(connected = if (left) it.connected + item else it.connected - item) }
                val refused = left && !links.isOn(item)
                setProblem(item, if (refused) "Il telefono non lo ha scollegato: disattivalo dalle impostazioni Bluetooth." else null)
            }
        }
    }

    /** Solo l'audio multimediale si può ricollegare da un'app; quello delle chiamate torna al prossimo collegamento. */
    private fun reconnectMedia(profile: Profile) {
        if (adapter == null || !BlePermissions.granted(context)) return
        val devices = try {
            adapter.bondedDevices.orEmpty().filter { it.type != BluetoothDevice.DEVICE_TYPE_LE && isWatch(it) }
        } catch (e: SecurityException) {
            emptyList()
        }
        devices.forEach { call(profile, "connect", it) }
    }

    private fun connectedWatch(profile: Profile): List<BluetoothDevice> = try {
        profile.proxy?.connectedDevices.orEmpty().filter(::isWatch)
    } catch (e: SecurityException) {
        emptyList()
    }

    private fun isWatch(device: BluetoothDevice): Boolean {
        val address = prefs.address ?: return false
        if (device.address == address) return true
        val watchName = adapter?.getRemoteDevice(address)?.name ?: WATCH_NAME
        return device.name?.let { WatchAudio.sameDevice(watchName, it) } ?: false
    }

    private fun call(profile: Profile, method: String, device: BluetoothDevice) {
        val proxy = profile.proxy ?: return
        try {
            proxy.javaClass.getMethod(method, BluetoothDevice::class.java).invoke(proxy, device)
        } catch (e: ReflectiveOperationException) {
            // Metodo assente o rifiutato da questa versione di Android: se ne accorge la verifica successiva.
        }
    }

    private fun setProblem(item: LinkItem, text: String?) =
        _state.update { it.copy(problems = if (text == null) it.problems - item else it.problems + (item to text)) }

    private companion object {
        const val VERIFY_MILLIS = 4_000L
    }
}
