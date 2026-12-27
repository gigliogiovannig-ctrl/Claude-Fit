package it.giglio.claudefit.data

import it.giglio.claudefit.domain.HealthKind
import it.giglio.claudefit.domain.Measurement
import it.giglio.claudefit.protocol.HistoryParser
import it.giglio.claudefit.protocol.RecordValue
import it.giglio.claudefit.protocol.SlotValue
import it.giglio.claudefit.protocol.WatchCommand
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** Legge dall'orologio le misure salvate: oggi e ieri, più il battito dei 7 giorni sui modelli che lo conservano. [ask] restituisce null se l'orologio non risponde. */
class HistoryReader(
    private val ask: suspend (WatchCommand, List<Int>) -> ByteArray?,
    private val save: suspend (List<Measurement>) -> Unit,
) {
    /** Chiede solo le misure in [wanted]. @return quelle per cui l'orologio ha risposto. */
    suspend fun read(
        clock: Clock = Clock.systemDefaultZone(),
        wanted: Set<HealthKind> = HealthKind.entries.toSet(),
    ): Set<HealthKind> {
        val run = Run(clock)
        val answered = mutableSetOf<HealthKind>()
        if (HealthKind.HEART_RATE in wanted && (run.heartRateDays() or
            run.records(HealthKind.HEART_RATE, WatchCommand.SINGLE_RECORDS, listOf(0x00), HistoryParser::records))
        ) answered += HealthKind.HEART_RATE
        if (HealthKind.OXYGEN in wanted && (run.blocks(HealthKind.OXYGEN, WatchCommand.OXYGEN_SLOTS) or
            run.records(HealthKind.OXYGEN, WatchCommand.SINGLE_RECORDS, listOf(0x02), HistoryParser::records))
        ) answered += HealthKind.OXYGEN
        if (HealthKind.STRESS in wanted && (run.stressDays() or
            run.records(HealthKind.STRESS, WatchCommand.STRESS, listOf(0x11, 0x02), HistoryParser::stressRecords))
        ) answered += HealthKind.STRESS
        return answered
    }

    private inner class Run(private val clock: Clock) {
        private var stored = 0

        /** Lo stesso battito può stare in 0x35 (due giorni), in 0xB6 (sette) o in entrambi, secondo il modello. */
        suspend fun heartRateDays(): Boolean {
            val before = stored
            val recent = blocks(HealthKind.HEART_RATE, WatchCommand.HEART_RATE_SLOTS)
            val firstDay = if (stored > before) 2 else 0
            val week = slots(
                HealthKind.HEART_RATE, WatchCommand.WEEK,
                (firstDay..6).flatMap { day -> (0..3).map { listOf(0x02, day, it) } }, HistoryParser::weekBlock,
            )
            return recent || week
        }

        suspend fun blocks(kind: HealthKind, command: WatchCommand) =
            slots(kind, command, command.payloads, HistoryParser::blocks)

        suspend fun stressDays() =
            slots(HealthKind.STRESS, WatchCommand.STRESS, listOf(listOf(0x11, 0x03, 0), listOf(0x11, 0x03, 1)), HistoryParser::stressDay)

        /** Si ferma alla prima richiesta senza risposta, per non attendere a vuoto tutte le altre. */
        private suspend fun slots(
            kind: HealthKind,
            command: WatchCommand,
            payloads: List<List<Int>>,
            parse: (ByteArray) -> List<SlotValue>?,
        ): Boolean {
            var answered = false
            for (payload in payloads) {
                val today = LocalDate.now(clock)
                val values = ask(command, payload)?.let(parse) ?: break
                answered = true
                // "Oggi" è relativo: se nel frattempo è passata la mezzanotte il giorno sarebbe sbagliato.
                if (LocalDate.now(clock) != today) break
                store(kind, values.map {
                    today.minusDays(it.daysAgo.toLong()).atTime(LocalTime.ofSecondOfDay(it.minuteOfDay * 60L)) to it.value
                })
            }
            return answered
        }

        suspend fun records(
            kind: HealthKind,
            command: WatchCommand,
            payload: List<Int>,
            parse: (ByteArray) -> List<RecordValue>?,
        ): Boolean {
            val values = ask(command, payload)?.let(parse) ?: return false
            store(kind, values.map { it.time to it.value })
            return true
        }

        /** Scarta gli intervalli senza misura e le date impossibili (orologio con l'ora non impostata). */
        private suspend fun store(kind: HealthKind, values: List<Pair<LocalDateTime, Int>>) {
            val latest = LocalDateTime.now(clock).plusMinutes(10)
            val valid = values.filter { (time, value) -> value in kind.valid && time > EARLIEST && time <= latest }
            if (valid.isEmpty()) return
            stored += valid.size
            save(valid.map { (time, value) ->
                Measurement(kind, time.atZone(clock.zone).toInstant().toEpochMilli(), time.toLocalDate(), value)
            })
        }
    }

    private companion object {
        val EARLIEST: LocalDateTime = LocalDateTime.of(2024, 1, 1, 0, 0)
    }
}
