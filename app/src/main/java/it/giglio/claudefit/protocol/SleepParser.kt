package it.giglio.claudefit.protocol

import it.giglio.claudefit.domain.SleepStage
import java.time.LocalDate
import java.time.LocalDateTime

data class SleepRecord(val time: LocalDateTime, val stage: SleepStage)

object SleepParser {
    private const val RECORD_SIZE = 3
    private const val PACKED_SIZE = 2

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
            record(data.u8(i), data.u8(i + 1), data.u8(i + 2), night) ?: return null
        }
    }

    /** 0xB6 01: due byte little-endian per fase, con tipo nei bit 0-3, ora nei bit 4-9 e minuto nei bit 10-15. */
    fun packedRecords(data: ByteArray, night: LocalDate): List<SleepRecord>? {
        if (data.size % PACKED_SIZE != 0) return null
        return (data.indices step PACKED_SIZE).map { i ->
            val packed = data.u8(i) or (data.u8(i + 1) shl 8)
            record(packed and 0xF, (packed shr 4) and 0x3F, packed shr 10, night) ?: return null
        }
    }

    /** L'ora si legge modulo 24: dopo la mezzanotte può arrivare come 24, 25 e così via. */
    private fun record(type: Int, rawHour: Int, minute: Int, night: LocalDate): SleepRecord? {
        val stage = when (type) {
            0 -> SleepStage.AWAKE
            1 -> SleepStage.LIGHT
            2 -> SleepStage.DEEP
            3 -> SleepStage.REM
            else -> return null
        }
        if (rawHour >= 48 || minute > 59) return null
        val hour = rawHour % 24
        val date = if (hour >= NIGHT_CHANGE_HOUR) night.minusDays(1) else night
        return SleepRecord(date.atTime(hour, minute), stage)
    }
}
