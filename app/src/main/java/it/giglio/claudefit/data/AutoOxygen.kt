package it.giglio.claudefit.data

import it.giglio.claudefit.ble.LinkState
import it.giglio.claudefit.domain.HealthKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Misura la saturazione da sola: il P5 non ne tiene uno storico automatico. */
class AutoOxygen(
    private val link: MeasureLink,
    private val measurer: HealthMeasurer,
    private val enabled: () -> Boolean,
    private val sessionRunning: () -> Boolean,
    private val historyRunning: () -> Boolean,
) {
    /** Una sola misura. @return l'esito da scrivere in Diagnostica. */
    suspend fun run(): String {
        if (!enabled()) return "spenta"
        withTimeoutOrNull(CONNECT_TIMEOUT) { link.state.first { it == LinkState.Connected } }
            ?: return "saltata, orologio non connesso"
        // Appena collegato parte lo storico: gli lascia il tempo di cominciare, poi aspetta che finisca.
        delay(START_DELAY)
        withTimeoutOrNull(BUSY_TIMEOUT) { while (historyRunning() || measurer.running) delay(1_000) }
            ?: return "saltata, orologio occupato"
        if (!enabled()) return "spenta"
        // Il sensore è lo stesso: una sessione di battito ha la precedenza.
        if (sessionRunning()) return "saltata, sessione di battito in corso"
        val job = measurer.start(HealthKind.OXYGEN, automatic = true) ?: return "saltata, misura in corso"
        job.join()
        return measurer.state.value?.error ?: "salvata"
    }

    companion object {
        const val INTERVAL_MILLIS = 30 * 60_000L
        const val CONNECT_TIMEOUT = 60_000L
        const val START_DELAY = 2_000L
        const val BUSY_TIMEOUT = 90_000L

        /** Durata massima di [run], con un margine. */
        const val MAX_MILLIS = 5 * 60_000L

        /** Prossimo scatto: ogni ora in punto e mezza. */
        fun next(now: Long): Long = (now / INTERVAL_MILLIS + 1) * INTERVAL_MILLIS
    }
}
