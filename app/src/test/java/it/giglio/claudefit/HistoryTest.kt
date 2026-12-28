package it.giglio.claudefit

import it.giglio.claudefit.data.HistoryReader
import it.giglio.claudefit.data.HistoryReport
import it.giglio.claudefit.ui.automaticText
import it.giglio.claudefit.domain.*
import it.giglio.claudefit.protocol.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
private fun reply(code: Int, vararg payload: Int) = CommandGuard.frame(code, payload.toList())

/** Come l'orologio: ora locale contata come GMT+8, little-endian. */
private fun stamp(time: LocalDateTime): ByteArray {
    val s = time.toEpochSecond(ZoneOffset.ofHours(8))
    return ByteArray(4) { (s shr (8 * it)).toByte() }
}

class PacketAssemblerTest {
    private val long = reply(0x35, *IntArray(73) { if (it == 0) 2 else 60 + it % 20 })

    @Test fun `ricompone una risposta divisa in notifiche da 20 byte`() {
        val assembler = PacketAssembler()
        val packets = long.toList().chunked(20).flatMap { assembler.feed(it.toByteArray()) }
        assertEquals(1, packets.size)
        assertEquals(0x35, packets[0].command)
        assertArrayEquals(long.copyOfRange(5, long.size), packets[0].payload)
    }

    @Test fun `separa due pacchetti nella stessa notifica`() =
        assertEquals(listOf(0xAB, 0xB9), PacketAssembler().feed(reply(0xAB, 2, 0) + reply(0xB9, 0x11, 2, 0)).map { it.command })

    @Test fun `accetta le intestazioni 10 e 20 e ignora i byte estranei`() {
        val assembler = PacketAssembler()
        assertEquals(1, assembler.feed(CommandGuard.frame(0x35, listOf(0, 70), extended = false)).size)
        assertEquals(1, assembler.feed(bytes(1, 2, 3) + reply(0x35, 0, 70)).size)
    }

    @Test fun `un pacchetto interrotto non rovina il successivo`() {
        val assembler = PacketAssembler()
        assertTrue(assembler.feed(long.copyOf(20)).isEmpty())
        assertEquals(listOf(0xAB), assembler.feed(reply(0xAB, 2, 0)).map { it.command })
    }

    @Test fun `la risposta deve ripetere la richiesta`() {
        val packet = WatchPacket(0xB9, bytes(0x11, 0x03, 1, 40))
        assertTrue(packet.answers(0xB9, listOf(0x11, 0x03, 1)))
        assertFalse(packet.answers(0xB9, listOf(0x11, 0x03, 0)))
        assertFalse(packet.answers(0xAB, listOf(0x11)))
        assertFalse(WatchPacket(0xB9, bytes(0x11)).answers(0xB9, listOf(0x11, 0x02)))
    }
}

class HistoryParserTest {
    /** Cattura reale di un MOYOUNG-V2 (eyadmkv/oraimo-watch6r): sei letture, poi nessun dato. */
    @Test fun `blocco di battito da cattura pubblicata`() {
        val slots = HistoryParser.blocks(bytes(0x00, 0x5F, 0x5B, 0x61, 0x5E, 0x6D, 0x6A) + ByteArray(66))!!
        assertEquals(72, slots.size)
        assertEquals(listOf(95, 91, 97, 94, 109, 106), slots.map { it.value }.filter { it != 0 })
        assertEquals(SlotValue(0, 25, 106), slots[5])
    }

    @Test fun `i blocchi da 4 a 7 sono di ieri`() {
        assertEquals(SlotValue(1, 18 * 60, 80), HistoryParser.blocks(bytes(7, 80))!!.single())
        assertEquals(SlotValue(0, 6 * 60 + 5, 81), HistoryParser.blocks(bytes(1, 80, 81))!![1])
        assertNull(HistoryParser.blocks(bytes(8, 80)))
        assertNull(HistoryParser.blocks(bytes()))
        assertNull(HistoryParser.blocks(ByteArray(74)))
    }

    @Test fun `stress ogni mezz'ora`() {
        assertEquals(SlotValue(1, 60, 55), HistoryParser.stressDay(bytes(0x11, 3, 1, 40, 0, 55))!![2])
        assertNull(HistoryParser.stressDay(ByteArray(3 + 49)))
        assertNull(HistoryParser.stressDay(bytes(0x11)))
    }

    @Test fun `misure singole con l'ora mostrata dall'orologio`() {
        val at = LocalDateTime.of(2026, 11, 29, 8, 0)
        assertEquals(listOf(RecordValue(at, 97)), HistoryParser.records(bytes(2, 0, 97) + stamp(at)))
        assertEquals(listOf(RecordValue(at, 57)), HistoryParser.stressRecords(bytes(0x11, 2, 0, 57) + stamp(at)))
        assertNull(HistoryParser.records(bytes(2, 0, 97, 1, 2)))
        // Byte dell'esempio nelle fonti (Vestcodes/blerivo): 00 6B 0B 6B = 29/11/2026 08:00 sull'orologio.
        assertEquals("00 6B 0B 6B", stamp(at).toHex())
    }
}

class HistoryReaderTest {
    private val zone = ZoneId.of("Europe/Rome")
    private val today = LocalDate.of(2026, 12, 26)
    private val clock = Clock.fixed(today.atTime(12, 0).atZone(zone).toInstant(), zone)
    private val saved = mutableListOf<Measurement>()
    private val asked = mutableListOf<Pair<WatchCommand, List<Int>>>()

    private fun read(clock: Clock = this.clock, watch: (WatchCommand, List<Int>) -> ByteArray?) = runBlocking {
        HistoryReader({ c, p -> asked += c to p; watch(c, p) }, { saved += it }).read(clock)
    }

    @Test fun `legge e data tutte le misure`() {
        val answered = read { command, p ->
            when (command) {
                WatchCommand.HEART_RATE_SLOTS -> bytes(p[0], 0, 60 + p[0])
                WatchCommand.OXYGEN_SLOTS -> bytes(p[0], if (p[0] == 0) 98 else 0)
                WatchCommand.SINGLE_RECORDS -> bytes(p[0], 0, if (p[0] == 2) 96 else 71) + stamp(today.atTime(11, 30))
                WatchCommand.STRESS -> if (p[1] == 3) bytes(0x11, 3, p[2], 0, 40) else bytes(0x11, 2, 0, 57) + stamp(today.atTime(9, 15))
                WatchCommand.WEEK -> null
                WatchCommand.HEART_RATE_TIMING, WatchCommand.OXYGEN_TIMING -> bytes(6)
                else -> error("mai richiesto")
            }
        }
        assertEquals(HealthKind.entries.toSet(), answered.keys)
        assertEquals(HistoryReport(true, 1, true), answered[HealthKind.OXYGEN])
        fun values(kind: HealthKind) = saved.filter { it.kind == kind }
            .associate { Instant.ofEpochMilli(it.timeMillis).atZone(zone).toLocalDateTime() to it.value }
        val yesterday = today.minusDays(1)
        assertEquals(
            mapOf(
                // Sono le 12:00: le 12:05 rientrano nel margine di 10 minuti, le 18:05 di oggi no.
                today.atTime(0, 5) to 60, today.atTime(6, 5) to 61, today.atTime(12, 5) to 62,
                yesterday.atTime(0, 5) to 64, yesterday.atTime(6, 5) to 65, yesterday.atTime(12, 5) to 66, yesterday.atTime(18, 5) to 67,
                today.atTime(11, 30) to 71,
            ),
            values(HealthKind.HEART_RATE),
        )
        assertEquals(mapOf(today.atStartOfDay() to 98, today.atTime(11, 30) to 96), values(HealthKind.OXYGEN))
        assertEquals(
            mapOf(today.atTime(0, 30) to 40, yesterday.atTime(0, 30) to 40, today.atTime(9, 15) to 57),
            values(HealthKind.STRESS),
        )
        assertTrue(saved.all { Instant.ofEpochMilli(it.timeMillis).atZone(zone).toLocalDate() == it.date })
    }

    @Test fun `il battito dei 7 giorni completa quello di oggi e ieri`() {
        val answered = read { command, p ->
            when (command) {
                WatchCommand.HEART_RATE_SLOTS -> bytes(p[0], 70)
                WatchCommand.WEEK -> if (p[0] == 2) bytes(2, p[1], p[2], 80 + p[1]) else null
                else -> null
            }
        }
        assertEquals(setOf(HealthKind.HEART_RATE), answered.keys)
        assertEquals((0..6).map { today.minusDays(it.toLong()) }.toSet(), saved.map { it.date }.toSet())
        assertEquals((2..6).toList(), asked.filter { it.first == WatchCommand.WEEK && it.second[0] == 2 }.map { it.second[1] }.distinct())
        assertEquals(setOf(86), saved.filter { it.date == today.minusDays(6) }.map { it.value }.toSet())
    }

    @Test fun `se 35 non ha dati il battito arriva tutto da B6`() {
        read { command, p ->
            when (command) {
                WatchCommand.HEART_RATE_SLOTS -> bytes(p[0]) + ByteArray(72)
                WatchCommand.WEEK -> if (p[0] == 2) bytes(2, p[1], p[2], 0, 75) else null
                else -> null
            }
        }
        assertTrue(saved.any { it.date == today && it.value == 75 })
        assertEquals(7, saved.map { it.date }.distinct().size)
    }

    @Test fun `sui modelli recenti la saturazione arriva da B6 07`() {
        val report = read { command, p ->
            if (command == WatchCommand.WEEK && p[0] == 7) bytes(7, p[1], *IntArray(48) { if (it == 3) 97 else 0 }) else null
        }.getValue(HealthKind.OXYGEN)
        assertEquals(HistoryReport(answered = true, values = 7, automatic = null), report)
        assertEquals((0..6L).map { today.minusDays(it).atTime(1, 30) },
            saved.map { Instant.ofEpochMilli(it.timeMillis).atZone(zone).toLocalDateTime() })
        assertTrue(asked.none { it.first == WatchCommand.OXYGEN_SLOTS || it.first == WatchCommand.OXYGEN_MINUTES })
    }

    @Test fun `una risposta di lunghezza ignota viene segnalata e non salvata`() {
        val report = read { command, p ->
            if (command == WatchCommand.WEEK && p[0] == 7) bytes(7, p[1], *IntArray(50) { 97 }) else null
        }.getValue(HealthKind.OXYGEN)
        assertTrue(report.unreadable && saved.isEmpty())
        assertTrue("formato" in automaticText(HealthKind.OXYGEN, report))
    }

    @Test fun `ultime misure di saturazione dalla cattura del P5`() {
        val records = HistoryParser.records(bytes(0x02, 0x06, 0x63, 0x88, 0x0B, 0x2E, 0x6B, 0x60, 0x81, 0xB7, 0x30, 0x6B))!!
        assertEquals(RecordValue(LocalDateTime.of(2026, 12, 25, 14, 22, 0), 99), records[0])
        assertEquals(96, records[1].value)
    }

    @Test fun `misura automatica della saturazione spenta`() {
        val report = read { command, p ->
            when (command) {
                WatchCommand.OXYGEN_SLOTS -> bytes(p[0]) + ByteArray(72)
                WatchCommand.OXYGEN_TIMING -> bytes(0)
                WatchCommand.SINGLE_RECORDS -> bytes(p[0], 0, 97) + stamp(today.atTime(8, 0))
                else -> null
            }
        }.getValue(HealthKind.OXYGEN)
        // La misura singola non conta come valore automatico.
        assertEquals(HistoryReport(answered = true, values = 0, automatic = false), report)
        assertTrue("spenta" in automaticText(HealthKind.OXYGEN, report))
    }

    @Test fun `senza blocchi la saturazione arriva dalle ultime 24 ore`() {
        read { command, p -> if (command == WatchCommand.OXYGEN_MINUTES) bytes(p[0], 96) else null }
        // Sono le 12:00, minuto 720: i blocchi da 10 in poi (minuto 720) sono di ieri.
        assertEquals(10, saved.count { it.date == today })
        assertEquals(10, saved.count { it.date == today.minusDays(1) })
        assertTrue(saved.all { it.timeMillis <= clock.millis() && it.timeMillis >= clock.millis() - 86_400_000 })
    }

    @Test fun `un orologio muto viene interrogato una volta per tipo`() {
        assertTrue(read { _, _ -> null }.isEmpty())
        assertEquals(12, asked.size)
        assertTrue(saved.isEmpty())
    }

    @Test fun `risponde ma non ha misure`() {
        val answered = read { command, p -> if (command == WatchCommand.OXYGEN_SLOTS) bytes(p[0]) + ByteArray(72) else null }
        assertEquals(setOf(HealthKind.OXYGEN), answered.keys)
        assertTrue(saved.isEmpty())
    }

    @Test fun `valori impossibili e date senza senso vengono scartati`() {
        read { command, p ->
            if (command == WatchCommand.SINGLE_RECORDS && p[0] == 2) {
                bytes(2, 0, 255) + stamp(today.atTime(8, 0)) + bytes(97) + stamp(LocalDateTime.of(1970, 1, 2, 0, 0)) +
                    bytes(97) + stamp(today.plusDays(1).atTime(8, 0)) + bytes(95) + stamp(today.atTime(8, 0))
            } else null
        }
        assertEquals(listOf(95), saved.map { it.value })
    }

    @Test fun `a mezzanotte non attribuisce i dati al giorno sbagliato`() {
        var now = today.atTime(23, 59, 59).atZone(zone).toInstant()
        val moving = object : Clock() {
            override fun getZone() = this@HistoryReaderTest.zone
            override fun withZone(zone: ZoneId) = this
            override fun instant(): Instant = now
        }
        read(moving) { command, p ->
            if (command != WatchCommand.HEART_RATE_SLOTS) return@read null
            now = now.plusSeconds(2)
            bytes(p[0], 70)
        }
        assertTrue(saved.isEmpty())
    }
}

class HealthChartTest {
    private fun m(minute: Int) = Measurement(HealthKind.STRESS, minute * 60_000L, LocalDate.EPOCH, 50)

    @Test fun `la linea si interrompe dopo un'ora senza dati`() =
        assertEquals(listOf(3, 1), HealthChart.split(listOf(m(0), m(30), m(90), m(151))).map { it.size })

    @Test fun `gli assi contengono sempre i dati`() {
        for (kind in HealthKind.entries) for (min in kind.valid) for (max in min..kind.valid.last) {
            val axis = HealthChart.axis(kind, min, max)
            assertTrue("$kind $min-$max: $axis", axis.first <= min && axis.last >= max && axis.count() in 3..12)
        }
    }
}
