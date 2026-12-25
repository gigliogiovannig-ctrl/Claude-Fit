package it.giglio.claudefit.data

import it.giglio.claudefit.ble.WatchClient
import it.giglio.claudefit.domain.HeartSample
import it.giglio.claudefit.domain.HeartStats
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class LiveSession(
    val id: Long,
    val startedAt: Long,
    val samples: List<HeartSample> = emptyList(),
    val stats: HeartStats? = null,
)

/** Registra la sessione. Ogni campione va subito nel database, così un'interruzione non lo perde. */
class SessionRecorder(
    private val client: WatchClient,
    private val dao: SessionDao,
    private val scope: CoroutineScope,
) {
    private val mutex = Mutex()
    private var collector: Job? = null
    private val _live = MutableStateFlow<LiveSession?>(null)
    val live: StateFlow<LiveSession?> = _live.asStateFlow()

    init {
        // Chiude le sessioni rimaste aperte se il processo era stato terminato dal sistema.
        scope.launch {
            mutex.withLock {
                dao.unfinished().filter { it.id != _live.value?.id }.forEach { finalize(it.id, null) }
            }
        }
    }

    suspend fun start() = mutex.withLock {
        if (_live.value != null) return@withLock
        val startedAt = System.currentTimeMillis()
        val id = dao.insertSession(SessionEntity(startedAt = startedAt))
        _live.value = LiveSession(id, startedAt)
        collector = scope.launch {
            client.heartRate.collect { sample ->
                val current = _live.value ?: return@collect
                val samples = current.samples + sample
                _live.value = current.copy(samples = samples, stats = HeartStats.of(samples))
                dao.insertSample(
                    SampleEntity(sessionId = id, timeMillis = sample.timeMillis, bpm = sample.bpm, contact = sample.contact),
                )
            }
        }
        client.setHeartRateEnabled(true)
    }

    suspend fun stop() = mutex.withLock {
        val current = _live.value ?: return@withLock
        client.setHeartRateEnabled(false)
        collector?.cancelAndJoin()
        collector = null
        finalize(current.id, System.currentTimeMillis())
        _live.value = null
    }

    /** Una sessione senza alcun campione non contiene dati e non viene conservata. */
    private suspend fun finalize(id: Long, endedAt: Long?) {
        val samples = dao.samples(id).map { it.toDomain() }
        if (samples.isEmpty()) {
            dao.delete(id)
            return
        }
        val stats = HeartStats.of(samples)
        dao.finish(id, endedAt ?: samples.last().timeMillis, stats?.min, stats?.average, stats?.max)
    }
}
