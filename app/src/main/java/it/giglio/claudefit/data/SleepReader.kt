package it.giglio.claudefit.data

import it.giglio.claudefit.protocol.SleepParser
import it.giglio.claudefit.protocol.SleepRecord
import it.giglio.claudefit.protocol.WatchCommand
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime

/** Legge le notti salvate: tre con 0x32 e 0x33, sette con 0xB6 sui modelli recenti. [ask] restituisce null se l'orologio non risponde. */
class SleepReader(
    private val ask: suspend (WatchCommand, List<Int>) -> ByteArray?,
    private val save: suspend (LocalDate, List<SleepRecord>) -> Unit,
) {
    private enum class Result { SILENT, EMPTY, SAVED }

    /** @return true se l'orologio ha risposto con dati leggibili ad almeno una richiesta. */
    suspend fun read(clock: Clock = Clock.systemDefaultZone()): Boolean {
        var answered = false
        var pastAnswers = true
        var weekAnswers = true
        for (nightsAgo in 0..6) {
            var result = when (nightsAgo) {
                0 -> night(clock, WatchCommand.SLEEP_LATEST, emptyList(), 0, SleepParser::records)
                1, 2 -> if (pastAnswers) {
                    // Se non risponde per la notte precedente non lo farà per quella prima.
                    night(clock, WatchCommand.SLEEP_PAST, listOf(nightsAgo + 2), nightsAgo, SleepParser::records)
                        .also { pastAnswers = it != Result.SILENT }
                } else Result.SILENT
                else -> Result.SILENT
            }
            if (result != Result.SILENT) answered = true
            if (result != Result.SAVED && weekAnswers) {
                result = night(clock, WatchCommand.WEEK, listOf(0x01, nightsAgo), nightsAgo, SleepParser::packedRecords)
                weekAnswers = result != Result.SILENT
                if (weekAnswers) answered = true
            }
        }
        return answered
    }

    private suspend fun night(
        clock: Clock,
        command: WatchCommand,
        payload: List<Int>,
        nightsAgo: Int,
        parse: (ByteArray, LocalDate) -> List<SleepRecord>?,
    ): Result {
        val current = SleepParser.currentNight(LocalDateTime.now(clock))
        val reply = ask(command, payload) ?: return Result.SILENT
        val night = current.minusDays(nightsAgo.toLong())
        val records = parse(reply.copyOfRange(payload.size, reply.size), night) ?: return Result.SILENT
        val now = LocalDateTime.now(clock)
        // Il cambio di notte durante la richiesta, o un'ora futura, indicano una data sbagliata.
        if (SleepParser.currentNight(now) != current || records.any { it.time > now.plusMinutes(10) }) return Result.EMPTY
        // Una risposta vuota non cancella una notte già salvata.
        if (records.isEmpty()) return Result.EMPTY
        save(night, records)
        return Result.SAVED
    }
}
