package it.giglio.claudefit.data

import it.giglio.claudefit.protocol.SleepParser
import it.giglio.claudefit.protocol.SleepRecord
import it.giglio.claudefit.protocol.WatchCommand
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime

/** Legge le ultime tre notti. [ask] restituisce null se l'orologio non risponde. */
class SleepReader(
    private val ask: suspend (WatchCommand, List<Int>) -> ByteArray?,
    private val save: suspend (LocalDate, List<SleepRecord>) -> Unit,
) {
    /** @return true se l'orologio ha risposto con dati leggibili ad almeno una richiesta. */
    suspend fun read(clock: Clock = Clock.systemDefaultZone()): Boolean {
        val latest = night(clock, WatchCommand.SLEEP_LATEST, emptyList(), nightsAgo = 0)
        val previous = night(clock, WatchCommand.SLEEP_PAST, listOf(3), nightsAgo = 1)
        // Se non risponde per la notte precedente non lo farà per quella prima.
        if (previous) night(clock, WatchCommand.SLEEP_PAST, listOf(4), nightsAgo = 2)
        return latest || previous
    }

    private suspend fun night(clock: Clock, command: WatchCommand, payload: List<Int>, nightsAgo: Long): Boolean {
        val current = SleepParser.currentNight(LocalDateTime.now(clock))
        val reply = ask(command, payload) ?: return false
        val night = current.minusDays(nightsAgo)
        val records = SleepParser.records(reply.copyOfRange(payload.size, reply.size), night) ?: return false
        val now = LocalDateTime.now(clock)
        // Il cambio di notte durante la richiesta, o un'ora futura, indicano una data sbagliata.
        if (SleepParser.currentNight(now) != current || records.any { it.time > now.plusMinutes(10) }) return true
        // Una risposta vuota non cancella una notte già salvata.
        if (records.isNotEmpty()) save(night, records)
        return true
    }
}
