package it.giglio.claudefit.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import it.giglio.claudefit.data.MeasureLink
import it.giglio.claudefit.domain.HeartSample
import it.giglio.claudefit.protocol.ActivityParser
import it.giglio.claudefit.protocol.ActivitySnapshot
import it.giglio.claudefit.protocol.BatteryParser
import it.giglio.claudefit.protocol.HeartRateParser
import it.giglio.claudefit.protocol.PacketAssembler
import it.giglio.claudefit.protocol.WatchCommand
import it.giglio.claudefit.protocol.WatchPacket
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

sealed interface LinkState {
    data object Idle : LinkState
    data object BluetoothOff : LinkState
    data object Connecting : LinkState
    data object Preparing : LinkState
    data object Connected : LinkState
    data class Reconnecting(val reason: String) : LinkState
    data class Failed(val reason: String) : LinkState
}

data class DeviceInfo(val manufacturer: String?, val software: String?, val firmware: String?)
data class CharacteristicInfo(val uuid: String, val properties: String)
data class ServiceInfo(val uuid: String, val characteristics: List<CharacteristicInfo>)
data class TimedActivity(val value: ActivitySnapshot, val timeMillis: Long)

/** Mantiene il collegamento con l'orologio, si riconnette da solo ed espone i dati decodificati. */
@SuppressLint("MissingPermission") // I permessi sono controllati in connect().
class WatchClient(private val context: Context, private val scope: CoroutineScope) : MeasureLink {
    val log = PacketLog()

    private val _state = MutableStateFlow<LinkState>(LinkState.Idle)
    override val state: StateFlow<LinkState> = _state.asStateFlow()
    private val _battery = MutableStateFlow<Int?>(null)
    val battery: StateFlow<Int?> = _battery.asStateFlow()
    private val _activity = MutableStateFlow<TimedActivity?>(null)
    val activity: StateFlow<TimedActivity?> = _activity.asStateFlow()
    private val _info = MutableStateFlow<DeviceInfo?>(null)
    val info: StateFlow<DeviceInfo?> = _info.asStateFlow()
    private val _services = MutableStateFlow<List<ServiceInfo>>(emptyList())
    val services: StateFlow<List<ServiceInfo>> = _services.asStateFlow()
    private val _heartRate = MutableSharedFlow<HeartSample>(extraBufferCapacity = 64)
    override val heartRate: SharedFlow<HeartSample> = _heartRate.asSharedFlow()
    private val _packets = MutableSharedFlow<WatchPacket>(extraBufferCapacity = 64)

    /** Pacchetti FEE3 completi. */
    override val packets: SharedFlow<WatchPacket> = _packets.asSharedFlow()

    private val adapter: BluetoothAdapter? = context.getSystemService(BluetoothManager::class.java)?.adapter
    private val bluetoothOn = MutableStateFlow(adapter?.isEnabled == true)
    private var job: Job? = null
    @Volatile private var link: GattLink? = null
    @Volatile private var heartRateWanted = false
    private val heartRateMutex = Mutex()
    val heartRateRequested: Boolean get() = heartRateWanted

    private class PendingQuery(val code: Int, val request: List<Int>, val reply: CompletableDeferred<ByteArray>)
    private val queryMutex = Mutex()
    @Volatile private var pendingQuery: PendingQuery? = null

    init {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                val on = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR) == BluetoothAdapter.STATE_ON
                bluetoothOn.value = on
                if (!on) link?.fail("Bluetooth spento.")
            }
        }
        ContextCompat.registerReceiver(
            context, receiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    fun connect(address: String) {
        val previous = job
        job = scope.launch {
            previous?.cancel()
            previous?.join()
            if (!BlePermissions.granted(context)) {
                _state.value = LinkState.Failed("Permessi Bluetooth mancanti.")
                return@launch
            }
            if (adapter == null) {
                _state.value = LinkState.Failed("Questo telefono non ha il Bluetooth.")
                return@launch
            }
            try {
                keepConnected(adapter, address)
            } catch (e: SecurityException) {
                _state.value = LinkState.Failed("Permesso Bluetooth revocato.")
            }
        }
    }

    /** Ferma collegamento e riconnessione. */
    fun disconnect() {
        val previous = job
        job = scope.launch {
            previous?.cancel()
            previous?.join()
            _state.value = LinkState.Idle
            _battery.value = null
            _activity.value = null
            _services.value = emptyList()
            _info.value = null
        }
    }

    private suspend fun keepConnected(adapter: BluetoothAdapter, address: String) {
        var failures = 0
        var reason = ""
        while (currentCoroutineContext().isActive) {
            if (!bluetoothOn.value) {
                _state.value = LinkState.BluetoothOff
                bluetoothOn.first { it }
                failures = 0
            }
            _state.value = if (failures == 0) LinkState.Connecting else LinkState.Reconnecting(reason)
            val packets = PacketAssembler()
            val current = GattLink(context, adapter.getRemoteDevice(address)) { uuid, data -> onNotification(uuid, data, packets) }
            // Assegnato subito: se il Bluetooth si spegne, anche un'attesa di connessione si sblocca.
            link = current
            try {
                // Dopo alcuni tentativi diretti lascia ad Android l'attesa a basso consumo.
                current.connect(autoConnect = failures >= DIRECT_ATTEMPTS)
                _state.value = LinkState.Preparing
                prepare(current)
                if (current.isClosed) throw GattException(current.awaitClosed())
                _state.value = LinkState.Connected
                log.event("Connesso")
                syncHeartRate()
                failures = 0
                reason = current.awaitClosed()
            } catch (e: GattException) {
                reason = e.message.orEmpty()
            } finally {
                link = null
                current.close()
            }
            log.event("Disconnesso: $reason")
            failures++
            _state.value = LinkState.Reconnecting(reason)
            delay(minOf(2_000L * failures, 15_000L))
        }
    }

    private suspend fun prepare(link: GattLink) {
        link.discoverServices()
        _services.value = link.services.map { s ->
            ServiceInfo(s.uuid.label, s.characteristics.map { CharacteristicInfo(it.uuid.label, it.propertyNames()) })
        }
        _info.value = DeviceInfo(
            readText(link, GattUuids.MANUFACTURER),
            readText(link, GattUuids.SOFTWARE),
            readText(link, GattUuids.FIRMWARE),
        )
        readValues(link)
        listOf(
            GattUuids.BATTERY_SERVICE to GattUuids.BATTERY_LEVEL,
            GattUuids.MOYOUNG_SERVICE to GattUuids.ACTIVITY,
            GattUuids.MOYOUNG_SERVICE to GattUuids.RESPONSE,
        ).forEach { (service, id) ->
            val c = link.find(service, id)
            if (c == null) {
                log.event("${id.label} non presente")
            } else if (c.has(BluetoothGattCharacteristic.PROPERTY_NOTIFY)) {
                optional("notifiche ${id.label}") { link.subscribe(c, true) }
            }
        }
    }

    private suspend fun readValues(link: GattLink) {
        link.find(GattUuids.BATTERY_SERVICE, GattUuids.BATTERY_LEVEL)?.let { c ->
            optional("lettura batteria") { onBattery(link.read(c)) }
        }
        link.find(GattUuids.MOYOUNG_SERVICE, GattUuids.ACTIVITY)?.let { c ->
            optional("lettura attività") { onActivity(link.read(c)) }
        }
    }

    private suspend fun readText(link: GattLink, id: UUID): String? =
        link.find(GattUuids.DEVICE_INFO, id)?.let { c ->
            optional("lettura ${id.label}") { link.read(c).decodeToString().trim('\u0000', ' ') }
        }

    /** Un dato mancante non deve impedire l'uso degli altri. */
    private suspend fun <T> optional(what: String, block: suspend () -> T): T? = try {
        block()
    } catch (e: GattException) {
        log.event("$what: ${e.message}")
        null
    }

    fun refresh() {
        val current = link ?: return
        if (_state.value == LinkState.Connected) scope.launch { readValues(current) }
    }

    /** Accende le notifiche del battito solo quando serve; vale anche dopo una riconnessione. */
    override fun setHeartRateEnabled(enabled: Boolean) {
        heartRateWanted = enabled
        scope.launch { syncHeartRate() }
    }

    private suspend fun syncHeartRate() = heartRateMutex.withLock {
        val current = link ?: return@withLock
        if (_state.value != LinkState.Connected || current.heartRateActive == heartRateWanted) return@withLock
        val wanted = heartRateWanted
        val c = current.find(GattUuids.HEART_RATE_SERVICE, GattUuids.HEART_RATE)
        if (c == null) {
            log.event("Servizio battito non presente")
            return@withLock
        }
        val done = optional("notifiche battito") {
            current.subscribe(c, wanted)
            true
        }
        if (done == true) current.heartRateActive = wanted
    }

    override suspend fun send(command: WatchCommand, payload: List<Int>): String? {
        val current = link ?: return "Orologio non connesso."
        return try {
            log.packet("FEE2 inviato", current.send(command, payload))
            null
        } catch (e: GattException) {
            e.message
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            "Comando non ancora verificato."
        }
    }

    /**
     * Legge un dato salvato nell'orologio.
     * @return il payload della risposta, o null se l'orologio non risponde in tempo.
     * @throws GattException se il collegamento non è disponibile.
     */
    suspend fun query(command: WatchCommand, payload: List<Int>): ByteArray? = queryMutex.withLock {
        val current = link
        if (current == null || _state.value != LinkState.Connected) throw GattException("Orologio non connesso.")
        // Registrata prima dell'invio: la risposta può arrivare prima della conferma di scrittura.
        val query = PendingQuery(command.code, payload, CompletableDeferred())
        pendingQuery = query
        try {
            log.packet("FEE2 inviato", current.send(command, payload))
            withTimeoutOrNull(QUERY_TIMEOUT) { query.reply.await() }
        } finally {
            pendingQuery = null
        }
    }

    private fun onResponse(data: ByteArray, packets: PacketAssembler) {
        log.packet("FEE3", data)
        for (packet in packets.feed(data)) {
            _packets.tryEmit(packet)
            val query = pendingQuery ?: continue
            if (packet.answers(query.code, query.request)) query.reply.complete(packet.payload)
        }
    }

    private fun onNotification(uuid: UUID, data: ByteArray, packets: PacketAssembler) {
        when (uuid) {
            GattUuids.HEART_RATE -> HeartRateParser.parse(data)?.let {
                _heartRate.tryEmit(HeartSample(System.currentTimeMillis(), it.bpm, it.contact))
            }
            GattUuids.BATTERY_LEVEL -> onBattery(data)
            GattUuids.ACTIVITY -> onActivity(data)
            GattUuids.RESPONSE -> onResponse(data, packets)
        }
    }

    private fun onBattery(data: ByteArray) {
        BatteryParser.parse(data)?.let { _battery.value = it }
    }

    private fun onActivity(data: ByteArray) {
        log.packet("FEE1", data)
        ActivityParser.parse(data)?.let { _activity.value = TimedActivity(it, System.currentTimeMillis()) }
    }

    private companion object {
        const val DIRECT_ATTEMPTS = 4
        const val QUERY_TIMEOUT = 4_000L
    }
}
