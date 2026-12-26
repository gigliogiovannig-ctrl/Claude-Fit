package it.giglio.claudefit.protocol

import it.giglio.claudefit.domain.SleepStage
import java.time.LocalDate
import java.time.LocalDateTime

data class SleepRecord(val time: LocalDateTime, val stage: SleepStage)

object SleepParser {
    private const val RECORD_SIZE = 3

    /** Alle 20:00 l'orologio chiude una notte e inizia la successiva. */
    private const val NIGHT_CHANGE_HOUR = 20

    /** Giorno del risveglio della notte che l'orologio considera "oggi". */
    fun currentNight(now: LocalDateTime): LocalDate = now.plusHours(24L - NIGHT_CHANGE_HOUR).toLocalDate()

    /**
     * 0x32 e 0x33: fase, ora e minuto di inizio. Le ore dalle 20 in poi sono della sera prima di [night].
     * @return null se i dati non hanno la forma documentata.
     */
    fun records(data: ByteArray, night: LocalDate): List<SleepRecord>? {
        if (data.size % RECORD_SIZE != 0) return null
        return (data.indices step RECORD_SIZE).map { i ->
            val stage = when (data.u8(i)) {
                0 -> SleepStage.AWAKE
                1 -> SleepStage.LIGHT
                2 -> SleepStage.DEEP
                3 -> SleepStage.REM
                else -> return null
            }
            val hour = data.u8(i + 1)
            val minute = data.u8(i + 2)
            if (hour > 23 || minute > 59) return null
            val date = if (hour >= NIGHT_CHANGE_HOUR) night.minusDays(1) else night
            SleepRecord(date.atTime(hour, minute), stage)
        }
    }
}
