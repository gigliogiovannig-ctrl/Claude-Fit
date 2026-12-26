package it.giglio.claudefit.data

import android.os.SystemClock
import it.giglio.claudefit.ble.GattException
import it.giglio.claudefit.ble.LinkState
import it.giglio.claudefit.ble.WatchClient
import it.giglio.claudefit.domain.HealthKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

/** [answered] è null finché non è stata completata una lettura. */
data class HistorySync(
    val running: Boolean = false,
    val finishedAt: Long? = null,
    val answered: Set<HealthKind>? = null,
    val sleepAnswered: Boolean? = null,
    val error: String? = null,
)

/**
 * Copia sul telefono lo storico dell'orologio, che conserva solo gli ultimi due giorni e tre notti.
 * Parte da sola a ogni collegamento, al massimo ogni [AUTO_INTERVAL].
 */
class HealthHistory(
    private val client: WatchClient,
    private val dao: MeasurementDao,
    private val sleepDao: SleepDao,
    private val scope: CoroutineScope,
) {
    private val mutex = Mutex()
    private val reader = HistoryReader(client::query) { values -> dao.save(values.map(MeasurementEntity::of)) }
    private val sleepReader = SleepReader(client::query) { night, records -> sleepDao.replace(night, records) }
    private var lastAttempt: Long? = null
    private val _sync = MutableStateFlow(HistorySync())
    val sync: StateFlow<HistorySync> = _sync.asStateFlow()

    init {
        scope.launch {
            client.state.collect { state ->
                // Conta il tentativo, non il successo: un errore ripetuto non deve causare un ciclo di letture.
                val recent = lastAttempt?.let { SystemClock.elapsedRealtime() - it < AUTO_INTERVAL } ?: false
                if (state == LinkState.Connected && !recent && !client.heartRateRequested) run()
            }
        }
    }

    fun refresh() {
        scope.launch { run() }
    }

    private suspend fun run() {
        if (!mutex.tryLock()) return
        try {
            lastAttempt = SystemClock.elapsedRealtime()
            _sync.update { it.copy(running = true, error = null) }
            val answered = reader.read()
            val sleepAnswered = sleepReader.read()
            val names = answered.map { it.name } + if (sleepAnswered) listOf("SLEEP") else emptyList()
            client.log.event("Storico letto: ${names.joinToString().ifEmpty { "nessuna risposta" }}")
            _sync.value = HistorySync(finishedAt = System.currentTimeMillis(), answered = answered, sleepAnswered = sleepAnswered)
        } catch (e: GattException) {
            _sync.update { it.copy(error = e.message) }
        } finally {
            _sync.update { it.copy(running = false) }
            mutex.unlock()
        }
    }

    private companion object {
        const val AUTO_INTERVAL = 10 * 60_000L
    }
}
