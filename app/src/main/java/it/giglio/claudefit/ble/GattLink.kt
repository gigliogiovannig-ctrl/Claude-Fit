package it.giglio.claudefit.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import it.giglio.claudefit.domain.LinkItem
import it.giglio.claudefit.protocol.CommandGuard
import it.giglio.claudefit.protocol.WatchCommand
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

class GattException(message: String) : Exception(message)

/**
 * Una singola connessione GATT. Android accetta una sola operazione alla volta:
 * [operation] le mette in fila e attende la risposta di ciascuna.
 */
@SuppressLint("MissingPermission") // WatchClient controlla i permessi prima di creare un GattLink.
class GattLink(
    private val context: Context,
    private val device: BluetoothDevice,
    private val onNotification: (UUID, ByteArray) -> Unit,
) {
    private enum class Kind { SERVICES, READ, WRITE, DESCRIPTOR }
    private class Pending(val kind: Kind, val uuid: UUID?, val result: CompletableDeferred<ByteArray>)

    private val queue = Mutex()
    @Volatile private var pending: Pending? = null
    @Volatile private var gatt: BluetoothGatt? = null
    private val connected = CompletableDeferred<Unit>()
    private val closed = CompletableDeferred<String>()
    var heartRateActive = false

    /** Dati per cui sono già state attivate le notifiche. */
    val activeData = mutableSetOf<LinkItem>()

    /** Diventa true se telefono e orologio concordano pacchetti più lunghi dei 20 byte di base. */
    @Volatile private var extendedMtu = false

    /** Byte che stanno in una sola scrittura. */
    @Volatile private var chunkSize = 20
    private val packetMutex = Mutex()
    @Volatile private var mtuReply: CompletableDeferred<Int>? = null

    val services: List<BluetoothGattService> get() = gatt?.services.orEmpty()

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                connected.complete(Unit)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) {
                fail(describe(status))
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                extendedMtu = mtu > 23
                chunkSize = (mtu - 3).coerceIn(20, 512)
            }
            mtuReply?.complete(mtu)
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) = finish(Kind.SERVICES, null, status)

        @Deprecated("Usato solo fino ad Android 12L")
        @Suppress("DEPRECATION")
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) =
            finish(Kind.READ, c.uuid, status, c.value ?: ByteArray(0))

        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int) =
            finish(Kind.READ, c.uuid, status, value)

        @Deprecated("Usato solo fino ad Android 12L")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) =
            onNotification(c.uuid, c.value?.copyOf() ?: ByteArray(0))

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) =
            onNotification(c.uuid, value)

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) =
            finish(Kind.WRITE, c.uuid, status)

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) =
            finish(Kind.DESCRIPTOR, d.characteristic.uuid, status)
    }

    /** Con [autoConnect] Android attende l'orologio a basso consumo, senza scadenza. */
    suspend fun connect(autoConnect: Boolean) {
        gatt = device.connectGatt(context, autoConnect, callback, BluetoothDevice.TRANSPORT_LE)
            ?: throw GattException("Android non ha avviato la connessione.")
        if (autoConnect) {
            connected.await()
        } else {
            withTimeoutOrNull(CONNECT_TIMEOUT) { connected.await() } ?: throw GattException("L'orologio non risponde.")
        }
    }

    suspend fun discoverServices() {
        operation(Kind.SERVICES, null, timeout = 20_000) { it.discoverServices() }
    }

    /** Chiede pacchetti più lunghi. Non è indispensabile: senza risposta si continua con quelli di base. */
    suspend fun requestMtu(): Int? = queue.withLock {
        val g = gatt
        if (g == null || closed.isCompleted) throw GattException("Orologio non connesso.")
        val reply = CompletableDeferred<Int>()
        mtuReply = reply
        try {
            if (!g.requestMtu(MTU)) null else withTimeoutOrNull(MTU_TIMEOUT) { reply.await() }
        } finally {
            mtuReply = null
        }
    }

    fun find(service: UUID, characteristic: UUID): BluetoothGattCharacteristic? =
        gatt?.getService(service)?.getCharacteristic(characteristic)

    suspend fun read(c: BluetoothGattCharacteristic): ByteArray =
        operation(Kind.READ, c.uuid) { it.readCharacteristic(c) }

    suspend fun subscribe(c: BluetoothGattCharacteristic, enabled: Boolean) {
        val descriptor = c.getDescriptor(GattUuids.CCCD) ?: throw GattException("Notifiche non disponibili su ${c.uuid.label}.")
        val value = if (enabled) BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE else BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
        operation(Kind.DESCRIPTOR, c.uuid) { g ->
            g.setCharacteristicNotification(c, enabled) && if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeDescriptor(descriptor, value) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                descriptor.value = value
                @Suppress("DEPRECATION")
                g.writeDescriptor(descriptor)
            }
        }
    }

    /** Unico punto dell'app che scrive su una caratteristica. Un pacchetto lungo parte in più scritture di fila. */
    suspend fun send(command: WatchCommand, payload: List<Int> = emptyList()): ByteArray {
        val data = CommandGuard.encode(command, payload, extendedMtu)
        val c = find(GattUuids.MOYOUNG_SERVICE, GattUuids.COMMAND) ?: throw GattException("Canale comandi non trovato.")
        check(CommandGuard.isWriteAllowed(c.uuid.short16 ?: -1, data)) { "Scrittura non consentita" }
        val type = if (c.has(BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)) {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        }
        packetMutex.withLock {
            val size = chunkSize
            for (start in data.indices step size) {
                write(c, data.copyOfRange(start, minOf(start + size, data.size)), type)
            }
        }
        return data
    }

    private suspend fun write(c: BluetoothGattCharacteristic, chunk: ByteArray, type: Int) {
        operation(Kind.WRITE, c.uuid) { g ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeCharacteristic(c, chunk, type) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                c.value = chunk
                c.writeType = type
                @Suppress("DEPRECATION")
                g.writeCharacteristic(c)
            }
        }
    }

    val isClosed: Boolean get() = closed.isCompleted

    /** Sospende finché la connessione cade e restituisce il motivo. */
    suspend fun awaitClosed(): String = closed.await()

    fun fail(reason: String) {
        closed.complete(reason)
        connected.completeExceptionally(GattException(reason))
        mtuReply?.completeExceptionally(GattException(reason))
        pending?.result?.completeExceptionally(GattException(reason))
    }

    fun close() {
        fail("Connessione chiusa.")
        gatt?.let {
            it.disconnect()
            it.close()
        }
        gatt = null
    }

    private suspend fun operation(
        kind: Kind,
        uuid: UUID?,
        timeout: Long = 10_000,
        start: (BluetoothGatt) -> Boolean,
    ): ByteArray = queue.withLock {
        val g = gatt
        if (g == null || closed.isCompleted) throw GattException("Orologio non connesso.")
        val current = Pending(kind, uuid, CompletableDeferred())
        pending = current
        try {
            // fail() può essere arrivato tra il controllo iniziale e l'assegnazione di pending.
            if (closed.isCompleted) throw GattException("Orologio non connesso.")
            if (!start(g)) throw GattException("Operazione Bluetooth rifiutata da Android.")
            withTimeoutOrNull(timeout) { current.result.await() } ?: run {
                // Dopo una scadenza lo stato GATT non è più affidabile: si riconnette da capo.
                val reason = "L'orologio non ha risposto in tempo."
                fail(reason)
                throw GattException(reason)
            }
        } finally {
            pending = null
        }
    }

    private fun finish(kind: Kind, uuid: UUID?, status: Int, value: ByteArray = ByteArray(0)) {
        val current = pending ?: return
        if (current.kind != kind || current.uuid != uuid) return
        if (status == BluetoothGatt.GATT_SUCCESS) {
            current.result.complete(value)
        } else {
            current.result.completeExceptionally(GattException(describe(status)))
        }
    }

    private companion object {
        const val CONNECT_TIMEOUT = 35_000L
        const val MTU = 512
        const val MTU_TIMEOUT = 5_000L

        fun describe(status: Int): String = when (status) {
            0, 0x13, 0x16 -> "Connessione chiusa."
            0x08 -> "Orologio fuori portata o spento."
            0x05, 0x0F, 0x89 -> "Associazione non valida: associa di nuovo l'orologio dalle impostazioni Bluetooth."
            0x85, 0x93 -> "Connessione non riuscita. L'orologio potrebbe essere lontano o occupato dall'app ufficiale."
            else -> "Errore Bluetooth (codice $status)."
        }
    }
}
