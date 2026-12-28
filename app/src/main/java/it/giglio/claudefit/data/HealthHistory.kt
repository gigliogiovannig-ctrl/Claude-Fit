package it.giglio.claudefit.data

import android.os.SystemClock
import it.giglio.claudefit.ble.GattException
import it.giglio.claudefit.ble.LinkState
import it.giglio.claudefit.ble.WatchClient
import it.giglio.claudefit.domain.HealthKind
import it.giglio.claudefit.domain.LinkItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

/** [answered]: per ogni misura richiesta, se l'orologio ha risposto. Quelle non richieste mancano (il sonno è null). */
data class HistorySync(
    val running: Boolean = false,
    val finishedAt: Long? = null,
    val answered: Map<HealthKind, Boolean> = emptyMap(),
    val sleepAnswered: Boolean? = null,
    val reports: Map<HealthKind, HistoryReport> = emptyMap(),
    val error: String? = null,
)

/**
 * Copia sul telefono lo storico dell'orologio, che conserva solo pochi giorni.
 * Parte da sola a ogni collegamento, al massimo ogni [AUTO_INTERVAL], e poi ogni [REPEAT_INTERVAL] finché resta collegato.
 */
class HealthHistory(
    private val client: WatchClient,
    private val dao: MeasurementDao,
    private val sleepDao: SleepDao,
    private val links: LinkPrefs,
    private val scope: CoroutineScope,
    private val measuring: () -> Boolean,
) {
    private val mutex = Mutex()
    private val reader = HistoryReader(
        client::query,
        save = { values -> dao.save(values.map(MeasurementEntity::of)) },
        alreadySaved = { dao.countNear(it.kind, it.value, it.timeMillis, SAME_MEASURE) > 0 },
    )
    private val sleepReader = SleepReader(client::query) { night, records -> sleepDao.replace(night, records) }
    @Volatile private var lastAttempt: Long? = null
    private val _sync = MutableStateFlow(HistorySync())
    val sync: StateFlow<HistorySync> = _sync.asStateFlow()

    init {
        scope.launch {
            // Il collegamento può durare giorni: senza ripetere la lettura, la notte appena passata non arriverebbe.
            client.state.collectLatest { state ->
                if (state != LinkState.Connected) return@collectLatest
                refreshIfOld()
                while (true) {
                    delay(CHECK_INTERVAL)
                    refreshIfOld(REPEAT_INTERVAL)
                }
            }
        }
        scope.launch {
            var previous = links.enabled.value
            links.enabled.collectLatest { now ->
                delay(1_500) // più voci accese di seguito: una sola lettura
                val added = (now - previous).any { it in LinkItem.HISTORY }
                previous = now
                if (added && client.state.value == LinkState.Connected && !client.heartRateRequested) {
                    scope.launch { run(wait = true) }
                }
            }
        }
    }

    /** Legge solo se l'ultimo tentativo è lontano e il sensore è libero. Conta il tentativo, non il successo: un errore non deve ripetersi di continuo. */
    fun refreshIfOld(age: Long = AUTO_INTERVAL) {
        val recent = lastAttempt?.let { SystemClock.elapsedRealtime() - it < age } ?: false
        if (client.state.value == LinkState.Connected && !recent && !client.heartRateRequested && !measuring()) refresh()
    }

    fun refresh() {
        scope.launch { run() }
    }

    private suspend fun run(wait: Boolean = false) {
        if (wait) mutex.lock() else if (!mutex.tryLock()) return
        try {
            lastAttempt = SystemClock.elapsedRealtime()
            _sync.update { it.copy(running = true, error = null) }
            val wanted = HealthKind.entries.filter { links.isOn(LinkItem.history(it)) }.toSet()
            val replies = reader.read(wanted = wanted)
            val answered = wanted.associateWith { it in replies }
            val sleepAnswered = if (links.isOn(LinkItem.SLEEP)) sleepReader.read() else null
            val names = replies.keys.map { it.name } + if (sleepAnswered == true) listOf("SLEEP") else emptyList()
            client.log.event("Storico letto: ${names.joinToString().ifEmpty { "nessuna risposta" }}")
            _sync.value = HistorySync(
                finishedAt = System.currentTimeMillis(), answered = answered, sleepAnswered = sleepAnswered, reports = replies,
            )
        } catch (e: GattException) {
            _sync.update { it.copy(error = e.message) }
        } finally {
            _sync.update { it.copy(running = false) }
            mutex.unlock()
        }
    }

    private companion object {
        const val AUTO_INTERVAL = 10 * 60_000L
        const val REPEAT_INTERVAL = 60 * 60_000L
        const val SAME_MEASURE = 2 * 60_000L
        const val CHECK_INTERVAL = 5 * 60_000L
    }
}
