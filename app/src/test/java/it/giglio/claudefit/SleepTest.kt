package it.giglio.claudefit

import it.giglio.claudefit.data.SleepReader
import it.giglio.claudefit.domain.SleepNight
import it.giglio.claudefit.domain.SleepPhase
import it.giglio.claudefit.domain.SleepStage.*
import it.giglio.claudefit.protocol.SleepParser
import it.giglio.claudefit.protocol.SleepRecord
import it.giglio.claudefit.protocol.WatchCommand
import it.giglio.claudefit.ui.hoursMinutes
import it.giglio.claudefit.ui.nightTitle
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
private val day = LocalDate.of(2026, 12, 26)

class SleepParserTest {
    /** Esempio dei test di eyadmkv/oraimo-watch6r: leggero 23:10, profondo 00:30, REM 01:05. */
    @Test fun `le ore dalle 20 sono della sera prima`() = assertEquals(
        listOf(
            SleepRecord(day.minusDays(1).atTime(23, 10), LIGHT),
            SleepRecord(day.atTime(0, 30), DEEP),
            SleepRecord(day.atTime(1, 5), REM),
        ),
        SleepParser.records(bytes(1, 23, 10, 2, 0, 30, 3, 1, 5), day),
    )

    @Test fun `l'ora 24 è mezzanotte`() =
        assertEquals(listOf(SleepRecord(day.atTime(0, 15), LIGHT)), SleepParser.records(bytes(1, 24, 15), day))

    /** 72 29 è l'esempio di Vestcodes/blerivo: profondo alle 23:10. */
    @Test fun `fasi in due byte`() {
        assertEquals(listOf(SleepRecord(day.minusDays(1).atTime(23, 10), DEEP)), SleepParser.packedRecords(bytes(0x72, 0x29), day))
        assertNull(SleepParser.packedRecords(bytes(0x72), day))
    }

    @Test fun `la notte cambia alle 20`() {
        assertEquals(day, SleepParser.currentNight(day.atTime(19, 59)))
        assertEquals(day.plusDays(1), SleepParser.currentNight(day.atTime(20, 0)))
        assertEquals(day, SleepParser.currentNight(day.atTime(2, 0)))
    }

    @Test fun `dati non documentati vengono rifiutati`() {
        for (bad in listOf(bytes(1, 23), bytes(4, 23, 0), bytes(1, 48, 0), bytes(1, 23, 60))) assertNull(SleepParser.records(bad, day))
        assertEquals(emptyList<SleepRecord>(), SleepParser.records(bytes(), day))
    }
}

class SleepNightTest {
    private fun min(m: Int) = m * 60_000L
    private fun night(vararg starts: Pair<Int, it.giglio.claudefit.domain.SleepStage>) =
        SleepNight.of(day, starts.map { min(it.first) to it.second })

    @Test fun `durate per fase e tempo dormito`() {
        val n = night(0 to AWAKE, 10 to LIGHT, 60 to DEEP, 100 to AWAKE, 105 to LIGHT, 130 to REM, 150 to AWAKE)!!
        assertEquals(listOf(min(75), min(40), min(20), min(5)), listOf(LIGHT, DEEP, REM, AWAKE).map(n::total))
        assertEquals(min(135), n.asleep)
        assertEquals(min(10) to min(150), n.start to n.end)
        assertFalse(n.open)
        assertEquals(n.end - n.start, n.phases.sumOf { it.millis })
    }

    @Test fun `la veglia dopo l'ultimo risveglio non conta`() {
        val n = night(0 to LIGHT, 60 to AWAKE, 200 to AWAKE)!!
        assertEquals(listOf(SleepPhase(LIGHT, 0, min(60))), n.phases)
    }

    @Test fun `senza risveglio l'ultima fase non viene inventata`() {
        val n = night(0 to LIGHT, 60 to DEEP)!!
        assertTrue(n.open)
        assertEquals(min(60), n.asleep)
        assertNull(night(0 to LIGHT))
    }

    @Test fun `fasi uguali di seguito si uniscono`() =
        assertEquals(1, night(0 to LIGHT, 30 to LIGHT, 60 to AWAKE)!!.phases.size)

    @Test fun `nessun sonno, nessuna notte`() {
        assertNull(night())
        assertNull(night(0 to AWAKE, 30 to AWAKE))
    }

    @Test fun `testi`() {
        assertEquals("7 h 05 min", hoursMinutes(min(425)))
        assertEquals("45 min", hoursMinutes(min(45)))
        assertEquals("Tra venerdì 25 e sabato 26 dicembre", nightTitle(day))
        assertEquals("Tra giovedì 31 dicembre e venerdì 1 gennaio", nightTitle(LocalDate.of(2027, 1, 1)))
    }
}

class SleepReaderTest {
    private val zone = ZoneId.of("Europe/Rome")
    private val saved = mutableMapOf<LocalDate, List<SleepRecord>>()
    private val asked = mutableListOf<List<Int>>()
    private fun read(at: LocalDateTime, watch: (WatchCommand, List<Int>) -> ByteArray?) =
        read(Clock.fixed(at.atZone(zone).toInstant(), zone), watch)
    private fun read(clock: Clock, watch: (WatchCommand, List<Int>) -> ByteArray?) = runBlocking {
        SleepReader({ c, p -> asked += listOf(c.code) + p; watch(c, p) }, { n, r -> saved[n] = r }).read(clock)
    }
    private fun full(p: List<Int>) = if (p.size == 2) null else p.map { it.toByte() }.toByteArray() + bytes(1, 23, 0, 0, 7, 0)

    @Test fun `al mattino legge le ultime tre notti`() {
        assertTrue(read(day.atTime(9, 0)) { _, p -> full(p) })
        assertEquals(setOf(day, day.minusDays(1), day.minusDays(2)), saved.keys)
        assertEquals(day.minusDays(1).atTime(23, 0), saved.getValue(day).first().time)
        assertEquals(day.minusDays(3).atTime(23, 0), saved.getValue(day.minusDays(2)).first().time)
        assertEquals(listOf(listOf(0x32), listOf(0x33, 3), listOf(0x33, 4)), asked.take(3))
    }

    @Test fun `le notti mancanti arrivano dall'archivio di 7 giorni`() {
        assertTrue(read(day.atTime(9, 0)) { c, p -> if (c == WatchCommand.WEEK) bytes(1, p[1], 0x72, 0x29, 0x71, 0x00) else null })
        assertEquals((0..6).map { day.minusDays(it.toLong()) }.toSet(), saved.keys)
        assertEquals(day.minusDays(7).atTime(23, 10), saved.getValue(day.minusDays(6)).first().time)
    }

    @Test fun `dopo le 20 la notte scorsa è già quella precedente`() {
        read(day.atTime(21, 0)) { c, p -> if (c == WatchCommand.SLEEP_LATEST) bytes() else full(p) }
        assertEquals(setOf(day, day.minusDays(1)), saved.keys)
    }

    @Test fun `una notte nel futuro viene scartata`() {
        // Orologio che alle 21 non ha ancora cambiato notte.
        read(day.atTime(21, 0)) { c, p -> if (c == WatchCommand.SLEEP_LATEST) full(p) else null }
        assertTrue(saved.isEmpty())
    }

    @Test fun `orologio muto o risposta sconosciuta`() {
        assertFalse(read(day.atTime(9, 0)) { _, _ -> null })
        assertEquals(listOf(listOf(0x32), listOf(0xB6, 1, 0), listOf(0x33, 3)), asked)
        assertFalse(read(day.atTime(9, 0)) { _, p -> p.map { it.toByte() }.toByteArray() + bytes(9, 9) })
        assertTrue(saved.isEmpty())
    }

    @Test fun `risposta vuota non sostituisce una notte salvata`() {
        assertTrue(read(day.atTime(9, 0)) { _, p -> p.map { it.toByte() }.toByteArray() })
        assertTrue(saved.isEmpty())
    }

    @Test fun `il cambio di notte durante la lettura annulla il salvataggio`() {
        var now = day.atTime(19, 59, 59).atZone(zone).toInstant()
        val moving = object : Clock() {
            override fun getZone() = this@SleepReaderTest.zone
            override fun withZone(zone: ZoneId) = this
            override fun instant(): Instant = now
        }
        read(moving) { c, p -> if (c == WatchCommand.SLEEP_LATEST) { now = now.plusSeconds(2); full(p) } else null }
        assertTrue(saved.isEmpty())
    }
}
