package it.giglio.claudefit

import it.giglio.claudefit.ble.LinkState
import it.giglio.claudefit.data.HealthMeasurer
import it.giglio.claudefit.data.MeasureLink
import it.giglio.claudefit.domain.*
import it.giglio.claudefit.protocol.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

private fun packet(code: Int, vararg v: Int) = WatchPacket(code, ByteArray(v.size) { v[it].toByte() })

class MeasureParserTest {
    @Test fun `risultati nella forma documentata`() {
        assertEquals(72, MeasureParser.parse(HealthKind.HEART_RATE, packet(0x6D, 72)))
        assertEquals(97, MeasureParser.parse(HealthKind.OXYGEN, packet(0x6B, 97)))
        assertEquals(57, MeasureParser.parse(HealthKind.STRESS, packet(0xB9, 0x11, 0, 57)))
    }

    @Test fun `conferme, valori nulli e altri pacchetti non sono risultati`() {
        for (v in listOf(0, 255)) {
            assertNull(MeasureParser.parse(HealthKind.HEART_RATE, packet(0x6D, v)))
            assertNull(MeasureParser.parse(HealthKind.OXYGEN, packet(0x6B, v)))
            assertNull(MeasureParser.parse(HealthKind.STRESS, packet(0xB9, 0x11, 0, v)))
        }
        assertNull(MeasureParser.parse(HealthKind.HEART_RATE, packet(0x6D)))
        assertNull(MeasureParser.parse(HealthKind.HEART_RATE, packet(0x6B, 97)))
        assertNull(MeasureParser.parse(HealthKind.STRESS, packet(0xB9, 0x11, 2, 57)))
        assertNull(MeasureParser.parse(HealthKind.STRESS, packet(0xB9, 0x11)))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class HealthMeasurerTest {
    private class FakeWatch : MeasureLink {
        override val state = MutableStateFlow<LinkState>(LinkState.Connected)
        override val packets = MutableSharedFlow<WatchPacket>(extraBufferCapacity = 8)
        override val heartRate = MutableSharedFlow<HeartSample>(extraBufferCapacity = 8)
        val sent = mutableListOf<String>()
        var streaming = false
        var sendError: String? = null
        var reply: WatchPacket? = null
        override fun setHeartRateEnabled(enabled: Boolean) { streaming = enabled }
        override suspend fun send(command: WatchCommand, payload: List<Int>): String? {
            sent += CommandGuard.encode(command, payload).drop(4).toByteArray().toHex()
            reply?.let { packets.tryEmit(it) }
            return sendError
        }
        fun beat(bpm: Int, contact: Contact = Contact.DETECTED) = heartRate.tryEmit(HeartSample(0, bpm, contact))
    }

    private val watch = FakeWatch()
    private val saved = mutableListOf<Measurement>()
    private fun TestScope.measurer() = HealthMeasurer(watch, backgroundScope) { saved += it }

    @Test fun `salva il risultato e non ferma un sensore gia spento`() = runTest {
        for ((kind, answer, start) in listOf(
            Triple(HealthKind.OXYGEN, packet(0x6B, 97), "6B 00"),
            Triple(HealthKind.STRESS, packet(0xB9, 0x11, 0, 57), "B9 01 00 00"),
            Triple(HealthKind.HEART_RATE, packet(0x6D, 72), "6D 00"),
        )) {
            watch.sent.clear()
            saved.clear()
            val m = measurer()
            m.start(kind)
            runCurrent()
            assertTrue(m.running)
            advanceTimeBy(30_000)
            watch.packets.emit(answer)
            runCurrent()
            assertFalse(m.running)
            assertNull(m.state.value!!.error)
            assertEquals(listOf(start), watch.sent)
            assertEquals(kind, saved.single().kind)
            assertEquals(LocalDate.now(), saved.single().date)
            assertFalse(watch.streaming)
        }
    }

    @Test fun `una risposta arrivata durante l'invio non va persa`() = runTest {
        watch.reply = packet(0x6B, 98)
        measurer().start(HealthKind.OXYGEN)
        runCurrent()
        assertEquals(98, saved.single().value)
    }

    @Test fun `il battito in continuo vale se manca il risultato finale`() = runTest {
        val m = measurer()
        m.start(HealthKind.HEART_RATE)
        runCurrent()
        assertTrue(watch.streaming)
        watch.beat(120, Contact.LOST)
        watch.beat(90)
        runCurrent()
        assertEquals(90, m.state.value!!.live)
        advanceTimeBy(HealthMeasurer.SETTLE_MILLIS - 1)
        watch.beat(75)
        advanceTimeBy(2)
        runCurrent()
        assertEquals(75, saved.single().value)
        assertEquals(listOf("6D 00", "6D FF"), watch.sent)
        assertFalse(watch.streaming)
    }

    @Test fun `senza risposta si ferma e avvisa`() = runTest {
        val m = measurer()
        m.start(HealthKind.OXYGEN)
        advanceTimeBy(HealthMeasurer.timeout(HealthKind.OXYGEN) + 1)
        assertFalse(m.running)
        assertNotNull(m.state.value!!.error)
        assertEquals(listOf("6B 00", "6B FF"), watch.sent)
        assertTrue(saved.isEmpty())
    }

    @Test fun `annullare ferma il sensore e permette una nuova misura`() = runTest {
        val m = measurer()
        m.start(HealthKind.HEART_RATE)
        runCurrent()
        m.start(HealthKind.OXYGEN)
        runCurrent()
        assertEquals(listOf("6D 00"), watch.sent)
        m.cancel()
        runCurrent()
        assertFalse(m.running)
        assertNull(m.state.value!!.error)
        assertEquals(listOf("6D 00", "6D FF"), watch.sent)
        m.start(HealthKind.STRESS)
        runCurrent()
        assertTrue(m.running)
    }

    @Test fun `se cade il collegamento la misura finisce con un errore`() = runTest {
        val m = measurer()
        m.start(HealthKind.STRESS)
        runCurrent()
        watch.state.value = LinkState.Reconnecting("")
        runCurrent()
        assertEquals("Orologio non connesso.", m.state.value!!.error)
        assertTrue(saved.isEmpty())
    }

    @Test fun `se l'invio fallisce mostra il motivo`() = runTest {
        watch.sendError = "Canale comandi non trovato."
        val m = measurer()
        m.start(HealthKind.OXYGEN)
        runCurrent()
        assertEquals("Canale comandi non trovato.", m.state.value!!.error)
        assertEquals(1, watch.sent.size)
    }
}

class PeriodTest {
    private val today = LocalDate.of(2026, 3, 2)

    @Test fun `la settimana sono sette giorni compreso oggi`() {
        val days = (-1L..40L).map { today.minusDays(it) }
        assertEquals((0L..6L).map { today.minusDays(it) }, days.filter { Period.WEEK.contains(it, today) })
        assertEquals(30, days.count { Period.MONTH.contains(it, today) })
    }

    @Test fun `la media pesa il numero di misure`() {
        assertNull(PeriodStats.of(emptyList()))
        assertEquals(
            PeriodStats(50, 70, 120),
            PeriodStats.of(listOf(DaySummary(today, 50, 60, 90, 3), DaySummary(today.minusDays(1), 70, 100, 120, 1))),
        )
    }
}
