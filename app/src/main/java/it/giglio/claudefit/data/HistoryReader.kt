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

/**
 * Esito della lettura dei valori automatici di una misura. [answered]: l'orologio ha risposto; [values]: quanti ne ha dati;
 * [automatic]: se la misura automatica è attiva sull'orologio, null se non lo dice; [unreadable]: ha risposto in un formato ignoto.
 */
data class HistoryReport(val answered: Boolean, val values: Int, val automatic: Boolean?, val unreadable: Boolean = false)

/** Legge dall'orologio le misure salvate: oggi e ieri, più battito e saturazione dei 7 giorni sui modelli che lo conservano. [ask] restituisce null se l'orologio non risponde. */
class HistoryReader(
    private val ask: suspend (WatchCommand, List<Int>) -> ByteArray?,
    private val save: suspend (List<Measurement>) -> Unit,
    /** Le misure avviate da Claude Fit sono già salvate, e l'orologio le conserva con un'ora di poco diversa. */
    private val alreadySaved: suspend (Measurement) -> Boolean = { false },
) {
    /** Chiede solo le misure in [wanted]. @return quelle per cui l'orologio ha risposto ad almeno una richiesta. */
    suspend fun read(
        clock: Clock = Clock.systemDefaultZone(),
        wanted: Set<HealthKind> = HealthKind.entries.toSet(),
    ): Map<HealthKind, HistoryReport> {
        val reports = mutableMapOf<HealthKind, HistoryReport>()
        for (kind in HealthKind.entries) {
            if (kind !in wanted) continue
            val run = Run(clock)
            val slots = when (kind) {
                HealthKind.HEART_RATE -> run.heartRateDays()
                HealthKind.OXYGEN -> run.oxygenDays()
                HealthKind.STRESS -> run.stressDays()
            }
            val values = run.stored
            val singles = when (kind) {
                HealthKind.HEART_RATE -> run.records(kind, WatchCommand.SINGLE_RECORDS, listOf(0x00), HistoryParser::records)
                HealthKind.OXYGEN -> run.records(kind, WatchCommand.SINGLE_RECORDS, listOf(0x02), HistoryParser::records)
                HealthKind.STRESS -> run.records(kind, WatchCommand.STRESS, listOf(0x11, 0x02), HistoryParser::stressRecords)
            }
            val automatic = when (kind) {
                HealthKind.HEART_RATE -> ask(WatchCommand.HEART_RATE_TIMING, emptyList())?.let(HistoryParser::timing)
                HealthKind.OXYGEN -> ask(WatchCommand.OXYGEN_TIMING, emptyList())?.let(HistoryParser::timing)
                HealthKind.STRESS -> null // nessuna fonte documenta come chiederlo
            }
            if (slots || singles || automatic != null || run.unreadable)
                reports[kind] = HistoryReport(slots, values, automatic, run.unreadable)
        }
        return reports
    }

    private inner class Run(private val clock: Clock) {
        var stored = 0
            private set
        var unreadable = false
            private set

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

        /** L'archivio dei modelli recenti; se non dà valori, i blocchi da 5 minuti e poi l'archivio minuto per minuto. */
        suspend fun oxygenDays(): Boolean {
            val week = slots(HealthKind.OXYGEN, WatchCommand.WEEK, (0..6).map { listOf(0x07, it) }, HistoryParser::oxygenDay)
            if (stored > 0) return true
            val today = slots(HealthKind.OXYGEN, WatchCommand.WEEK, listOf(listOf(0x0A, 0)), HistoryParser::oxygenDay)
            if (stored > 0) return true
            val blocks = blocks(HealthKind.OXYGEN, WatchCommand.OXYGEN_SLOTS)
            if (stored > 0) return true
            val minutes = slots(HealthKind.OXYGEN, WatchCommand.OXYGEN_MINUTES, WatchCommand.OXYGEN_MINUTES.payloads) {
                val now = LocalTime.now(clock)
                HistoryParser.minuteRing(it, now.hour * 60 + now.minute)
            }
            return week || today || blocks || minutes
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
                val reply = ask(command, payload) ?: break
                val values = parse(reply)
                if (values == null) {
                    unreadable = true
                    break
                }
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
            store(kind, values.map { it.time to it.value }, skipSaved = true)
            return true
        }

        /** Scarta gli intervalli senza misura e le date impossibili (orologio con l'ora non impostata). */
        private suspend fun store(kind: HealthKind, values: List<Pair<LocalDateTime, Int>>, skipSaved: Boolean = false) {
            val latest = LocalDateTime.now(clock).plusMinutes(10)
            val valid = values.filter { (time, value) -> value in kind.valid && time > EARLIEST && time <= latest }
            if (valid.isEmpty()) return
            stored += valid.size
            val measurements = valid.map { (time, value) ->
                Measurement(kind, time.atZone(clock.zone).toInstant().toEpochMilli(), time.toLocalDate(), value)
            }.filterNot { skipSaved && alreadySaved(it) }
            if (measurements.isNotEmpty()) save(measurements)
        }
    }

    private companion object {
        val EARLIEST: LocalDateTime = LocalDateTime.of(2024, 1, 1, 0, 0)
    }
}
