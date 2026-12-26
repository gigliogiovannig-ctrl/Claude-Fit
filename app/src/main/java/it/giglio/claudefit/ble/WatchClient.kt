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
import it.giglio.claudefit.data.LinkPrefs
import it.giglio.claudefit.data.MeasureLink
import it.giglio.claudefit.domain.HeartSample
import it.giglio.claudefit.domain.LinkItem
import it.giglio.claudefit.protocol.ActivityParser
import it.giglio.claudefit.protocol.ActivitySnapshot
import it.giglio.claudefit.protocol.BatteryParser
import it.giglio.claudefit.protocol.HeartRateParser
import it.giglio.claudefit.protocol.PacketAssembler
import it.giglio.claudefit.protocol.WatchCommand
import it.giglio.claudefit.protocol.WatchPacket
import it.giglio.claudefit.protocol.u8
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
class WatchClient(
    private val context: Context,
    private val scope: CoroutineScope,
    private val links: LinkPrefs,
) : MeasureLink {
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
    private val dataMutex = Mutex()
    val heartRateRequested: Boolean get() = heartRateWanted

    private class PendingQuery(val code: Int, val request: List<Int>, val reply: CompletableDeferred<ByteArray>)
    private val queryMutex = Mutex()
    @Volatile private var pendingQuery: PendingQuery? = null
    @Volatile private var hideResponse = false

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
        scope.launch {
            links.enabled.collect {
                val current = link
                if (current != null && _state.value == LinkState.Connected) syncData(current)
                if (!links.isOn(LinkItem.BATTERY)) _battery.value = null
                if (!links.isOn(LinkItem.ACTIVITY)) _activity.value = null
            }
        }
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
                syncData(current) // le scelte possono essere cambiate durante la preparazione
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
        // Come l'app ufficiale: senza, le risposte lunghe dello storico arrivano spezzate in blocchi da 20 byte.
        optional("MTU") { log.event("MTU: ${link.requestMtu() ?: "nessuna risposta"}") }
        _services.value = link.services.map { s ->
            ServiceInfo(s.uuid.label, s.characteristics.map { CharacteristicInfo(it.uuid.label, it.propertyNames()) })
        }
        _info.value = DeviceInfo(
            readText(link, GattUuids.MANUFACTURER),
            readText(link, GattUuids.SOFTWARE),
            readText(link, GattUuids.FIRMWARE),
        )
        syncData(link)
        subscribe(link, GattUuids.MOYOUNG_SERVICE, GattUuids.RESPONSE, true)
    }

    private suspend fun subscribe(link: GattLink, service: UUID, id: UUID, enabled: Boolean) {
        val c = link.find(service, id)
        if (c == null) {
            log.event("${id.label} non presente")
        } else if (c.has(BluetoothGattCharacteristic.PROPERTY_NOTIFY)) {
            optional("notifiche ${id.label}") { link.subscribe(c, enabled) }
        }
    }

    /** Legge e segue batteria e attività solo se sono selezionate in "Cosa collegare". */
    private suspend fun syncData(link: GattLink) = dataMutex.withLock {
        for ((item, service, id) in DATA) {
            val wanted = links.isOn(item)
            if (wanted == (item in link.activeData)) continue
            if (wanted) readValue(link, item, service, id)
            subscribe(link, service, id, wanted)
            if (wanted) link.activeData += item else link.activeData -= item
        }
    }

    private suspend fun readValue(link: GattLink, item: LinkItem, service: UUID, id: UUID) {
        val c = link.find(service, id) ?: return
        optional("lettura ${id.label}") {
            val data = link.read(c)
            if (item == LinkItem.BATTERY) onBattery(data) else onActivity(data)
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
        if (_state.value == LinkState.Connected) scope.launch {
            for ((item, service, id) in DATA) if (links.isOn(item)) readValue(current, item, service, id)
        }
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
        val current = link
        if (current == null || _state.value != LinkState.Connected) return "Orologio non connesso."
        return try {
            val data = current.send(command, payload)
            // La diagnostica si può condividere: il testo delle notifiche non deve finirci.
            if (command == WatchCommand.SEND_MESSAGE) log.event("Notifica inviata (${data.size} byte)") else log.packet("FEE2 inviato", data)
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
            withTimeoutOrNull(QUERY_TIMEOUT) { query.reply.await() }.also {
                if (it == null) log.event("Nessuna risposta a %02X %s".format(command.code, payload.joinToString(" ") { b -> "%02X".format(b) }).trim())
            }
        } finally {
            pendingQuery = null
        }
    }

    private fun onResponse(data: ByteArray, packets: PacketAssembler) {
        // La risposta può ripetere il testo della notifica, anche nei frammenti successivi: non va nel log.
        if (data.size >= 5 && data.u8(0) == 0xFE && data.u8(1) == 0xEA) hideResponse = data.u8(4) == WatchCommand.SEND_MESSAGE.code
        if (!hideResponse) log.packet("FEE3", data)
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
        if (!links.isOn(LinkItem.BATTERY)) return
        BatteryParser.parse(data)?.let { _battery.value = it }
    }

    private fun onActivity(data: ByteArray) {
        if (!links.isOn(LinkItem.ACTIVITY)) return
        log.packet("FEE1", data)
        ActivityParser.parse(data)?.let { _activity.value = TimedActivity(it, System.currentTimeMillis()) }
    }

    private companion object {
        val DATA = listOf(
            Triple(LinkItem.BATTERY, GattUuids.BATTERY_SERVICE, GattUuids.BATTERY_LEVEL),
            Triple(LinkItem.ACTIVITY, GattUuids.MOYOUNG_SERVICE, GattUuids.ACTIVITY),
        )
        const val DIRECT_ATTEMPTS = 4
        const val QUERY_TIMEOUT = 4_000L
    }
}
