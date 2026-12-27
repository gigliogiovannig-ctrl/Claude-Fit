package it.giglio.claudefit.protocol

import java.time.LocalDateTime
import java.time.ZoneOffset

/** Valore automatico: [minuteOfDay] è l'inizio dell'intervallo, nell'ora mostrata dall'orologio. */
data class SlotValue(val daysAgo: Int, val minuteOfDay: Int, val value: Int)

/** Misura singola, con l'ora mostrata dall'orologio. */
data class RecordValue(val time: LocalDateTime, val value: Int)

/** Storico salvato nell'orologio. Restituisce null se la risposta non ha la forma documentata. */
object HistoryParser {
    private const val SLOTS_PER_BLOCK = 72
    private const val RECORD_SIZE = 5
    private const val WATCH_UTC_OFFSET_SECONDS = 8 * 3600L

    /** 0x35 e 0x3C: indice del blocco, poi un byte ogni 5 minuti per 6 ore. */
    fun blocks(payload: ByteArray): List<SlotValue>? {
        if (payload.isEmpty() || payload.size > SLOTS_PER_BLOCK + 1) return null
        val index = payload.u8(0)
        if (index > 7) return null
        val start = index % 4 * SLOTS_PER_BLOCK * 5
        return (1 until payload.size).map { SlotValue(index / 4, start + (it - 1) * 5, payload.u8(it)) }
    }

    /**
     * 0x3E: indice del blocco, poi un byte al minuto. Copre le ultime 24 ore:
     * i minuti da [nowMinute] in poi non sono ancora passati oggi, quindi sono di ieri.
     */
    fun minuteRing(payload: ByteArray, nowMinute: Int): List<SlotValue>? {
        if (payload.isEmpty() || payload.size > SLOTS_PER_BLOCK + 1 || payload.u8(0) > 19) return null
        val start = payload.u8(0) * SLOTS_PER_BLOCK
        return (1 until payload.size).map {
            val minute = start + it - 1
            SlotValue(if (minute < nowMinute) 0 else 1, minute, payload.u8(it))
        }
    }

    /** 0x2F e 0x8E: intervallo della misura automatica, 0 = spenta. */
    fun timing(payload: ByteArray): Boolean? = if (payload.size == 1) payload.u8(0) != 0 else null

    /** 0xB6 02: sottocomando, giorni fa, blocco di 6 ore, poi un byte ogni 5 minuti. */
    fun weekBlock(payload: ByteArray): List<SlotValue>? {
        if (payload.size !in 3..(3 + SLOTS_PER_BLOCK) || payload.u8(1) > 6 || payload.u8(2) > 3) return null
        val start = payload.u8(2) * SLOTS_PER_BLOCK * 5
        return (3 until payload.size).map { SlotValue(payload.u8(1), start + (it - 3) * 5, payload.u8(it)) }
    }

    /**
     * 0xB6 07 e 0xB6 0A: sottocomando, giorni fa, poi i valori del giorno da mezzanotte.
     * Sono documentati solo i 48 valori ogni 30 minuti e i 288 ogni 5: ogni altra lunghezza è un formato ignoto.
     */
    fun oxygenDay(payload: ByteArray): List<SlotValue>? {
        val count = payload.size - 2
        if (count !in listOf(0, 48, 288) || payload.u8(1) > 6) return null
        return (0 until count).map { SlotValue(payload.u8(1), it * 24 * 60 / count, payload.u8(it + 2)) }
    }

    /** 0xB9 11 03: giorni fa, poi un byte ogni 30 minuti da mezzanotte. */
    fun stressDay(payload: ByteArray): List<SlotValue>? {
        if (payload.size !in 3..(3 + 48) || payload.u8(2) > 1) return null
        return (3 until payload.size).map { SlotValue(payload.u8(2), (it - 3) * 30, payload.u8(it)) }
    }

    /** 0xAB: tipo e un byte ignoto, poi le misure. */
    fun records(payload: ByteArray): List<RecordValue>? = records(payload, header = 2)

    /** 0xB9 11 02: gruppo, sottocomando e un byte ignoto, poi le misure. */
    fun stressRecords(payload: ByteArray): List<RecordValue>? = records(payload, header = 3)

    /** Ogni misura: valore e secondi little-endian. L'orologio conta la propria ora locale come se fosse GMT+8. */
    private fun records(payload: ByteArray, header: Int): List<RecordValue>? {
        if (payload.size < header || (payload.size - header) % RECORD_SIZE != 0) return null
        return (header until payload.size step RECORD_SIZE).map { i ->
            val seconds = payload.u24le(i + 1).toLong() or (payload.u8(i + 4).toLong() shl 24)
            RecordValue(LocalDateTime.ofEpochSecond(seconds + WATCH_UTC_OFFSET_SECONDS, 0, ZoneOffset.UTC), payload.u8(i))
        }
    }
}
