package it.giglio.claudefit.data

import it.giglio.claudefit.ble.LinkState
import it.giglio.claudefit.domain.HealthKind
import it.giglio.claudefit.domain.HeartSample
import it.giglio.claudefit.domain.Measurement
import it.giglio.claudefit.protocol.MeasureParser
import it.giglio.claudefit.protocol.WatchCommand
import it.giglio.claudefit.protocol.WatchPacket
import it.giglio.claudefit.protocol.measureCommand
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Clock
import java.time.LocalDate

/** Ciò che serve del collegamento per misurare: separato da WatchClient per poterlo provare senza Android. */
interface MeasureLink {
    val state: StateFlow<LinkState>
    val packets: SharedFlow<WatchPacket>
    val heartRate: SharedFlow<HeartSample>
    fun setHeartRateEnabled(enabled: Boolean)

    /** @return null se inviato, altrimenti il messaggio d'errore. */
    suspend fun send(command: WatchCommand, payload: List<Int> = emptyList()): String?
}

/** Ultima misura chiesta. [live] è il battito provvisorio mentre la misura è in corso. */
data class MeasureState(
    val kind: HealthKind,
    val startedAt: Long,
    val running: Boolean = true,
    val live: Int? = null,
    val error: String? = null,
    val automatic: Boolean = false,
)

/** Avvia una misura sull'orologio, su richiesta dell'utente o di [AutoOxygen]. Una sola alla volta: il sensore è lo stesso. */
class HealthMeasurer(
    private val link: MeasureLink,
    private val scope: CoroutineScope,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val save: suspend (Measurement) -> Unit,
) {
    private var job: Job? = null
    private val _state = MutableStateFlow<MeasureState?>(null)
    val state: StateFlow<MeasureState?> = _state.asStateFlow()
    val running: Boolean get() = _state.value?.running == true

    /** @return null se c'è già una misura in corso. */
    @Synchronized
    fun start(kind: HealthKind, automatic: Boolean = false): Job? {
        if (running) return null
        _state.value = MeasureState(kind, clock.millis(), automatic = automatic)
        return scope.launch {
            var error: String? = null
            try {
                error = measure(kind)
            } finally {
                _state.update { it?.copy(running = false, live = null, error = error) }
            }
        }.also { job = it }
    }

    fun cancel() {
        job?.cancel()
    }

    private class Outcome(val value: Int? = null, val error: String? = null)

    /** @return null se la misura è stata salvata, altrimenti il messaggio d'errore. */
    private suspend fun measure(kind: HealthKind): String? = coroutineScope {
        val outcome = CompletableDeferred<Outcome>()
        var live: Int? = null
        // Il sensore si ferma da solo solo quando manda il risultato.
        var sensorOn = false
        // UNDISPATCHED: in ascolto già prima dell'invio, così nessuna risposta va persa.
        val listeners = launch(start = CoroutineStart.UNDISPATCHED) {
            launch(start = CoroutineStart.UNDISPATCHED) {
                link.packets.collect { packet ->
                    MeasureParser.parse(kind, packet)?.let {
                        sensorOn = false
                        outcome.complete(Outcome(it))
                    }
                }
            }
            launch(start = CoroutineStart.UNDISPATCHED) {
                link.state.first { it != LinkState.Connected }
                sensorOn = false
                outcome.complete(Outcome(error = "Orologio non connesso."))
            }
            // Alcuni modelli mandano il battito solo in continuo, senza un risultato finale.
            if (kind == HealthKind.HEART_RATE) launch(start = CoroutineStart.UNDISPATCHED) {
                link.heartRate.collect { sample ->
                    if (!sample.isValid || sample.bpm !in kind.valid) return@collect
                    val first = live == null
                    live = sample.bpm
                    _state.update { it?.copy(live = sample.bpm) }
                    if (first) launch {
                        delay(SETTLE_MILLIS)
                        outcome.complete(Outcome(live))
                    }
                }
            }
        }
        try {
            if (kind == HealthKind.HEART_RATE) link.setHeartRateEnabled(true)
            sensorOn = true
            link.send(kind.measureCommand, kind.measureCommand.payloads.first())?.let {
                sensorOn = false
                return@coroutineScope it
            }
            val result = withTimeoutOrNull(timeout(kind)) { outcome.await() } ?: Outcome(live)
            val value = result.value
                ?: return@coroutineScope result.error ?: "Nessun risultato: controlla che l'orologio sia ben aderente al polso e riprova."
            save(Measurement(kind, clock.millis(), LocalDate.now(clock), value))
            null
        } finally {
            listeners.cancel()
            withContext(NonCancellable) {
                if (kind == HealthKind.HEART_RATE) link.setHeartRateEnabled(false)
                // Per lo stress nessuna fonte documenta un comando di arresto: finisce da solo.
                val stop = kind.measureCommand.payloads.getOrNull(1)
                if (sensorOn && stop != null) link.send(kind.measureCommand, stop)
            }
        }
    }

    companion object {
        const val SETTLE_MILLIS = 15_000L

        /** La saturazione richiede circa 75 secondi. */
        fun timeout(kind: HealthKind): Long = if (kind == HealthKind.HEART_RATE) 60_000L else 120_000L
    }
}
