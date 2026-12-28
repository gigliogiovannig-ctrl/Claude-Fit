package it.giglio.claudefit

import it.giglio.claudefit.ble.LinkState
import it.giglio.claudefit.data.AutoOxygen
import it.giglio.claudefit.data.HealthMeasurer
import it.giglio.claudefit.data.HistoryReader
import it.giglio.claudefit.data.MeasureLink
import it.giglio.claudefit.domain.*
import it.giglio.claudefit.protocol.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

@OptIn(ExperimentalCoroutinesApi::class)
class AutoOxygenTest {
    private class Watch(val reply: Int?) : MeasureLink {
        override val state = MutableStateFlow<LinkState>(LinkState.Connected)
        override val packets = MutableSharedFlow<WatchPacket>(extraBufferCapacity = 8)
        override val heartRate = MutableSharedFlow<HeartSample>()
        val sent = mutableListOf<List<Int>>()
        override fun setHeartRateEnabled(enabled: Boolean) = Unit
        override suspend fun send(command: WatchCommand, payload: List<Int>): String? {
            sent += listOf(command.code) + payload
            if (payload == listOf(0) && reply != null) packets.tryEmit(WatchPacket(0x6B, byteArrayOf(reply.toByte())))
            return null
        }
    }

    private val saved = mutableListOf<Measurement>()
    private var on = true
    private var session = false
    private var history = false

    private fun TestScope.auto(watch: Watch) =
        AutoOxygen(watch, HealthMeasurer(watch, backgroundScope) { saved += it }, { on }, { session }, { history })

    @Test fun `misura e salva`() = runTest {
        val watch = Watch(97)
        assertEquals("salvata", auto(watch).run())
        assertEquals(listOf(97), saved.map { it.value })
        assertEquals(listOf(listOf(0x6B, 0)), watch.sent)
    }

    @Test fun `spenta, in sessione o scollegata non tocca il sensore`() = runTest {
        val watch = Watch(97)
        on = false
        auto(watch).run()
        on = true
        session = true
        auto(watch).run()
        session = false
        watch.state.value = LinkState.Connecting
        auto(watch).run()
        assertTrue(watch.sent.isEmpty() && saved.isEmpty())
    }

    @Test fun `aspetta la fine dello storico, ma non all'infinito`() = runTest {
        val watch = Watch(97)
        history = true
        val run = async { auto(watch).run() }
        testScheduler.advanceTimeBy(30_000)
        assertTrue(watch.sent.isEmpty())
        history = false
        assertEquals("salvata", run.await())
        history = true
        assertEquals("saltata, orologio occupato", auto(watch).run())
    }

    @Test fun `senza risultato ferma il sensore entro il tempo massimo`() = runTest {
        val watch = Watch(null)
        assertNotEquals("salvata", auto(watch).run())
        assertEquals(listOf(listOf(0x6B, 0), listOf(0x6B, 0xFF)), watch.sent)
        assertTrue(currentTime < AutoOxygen.MAX_MILLIS)
        assertTrue(
            AutoOxygen.CONNECT_TIMEOUT + AutoOxygen.START_DELAY + AutoOxygen.BUSY_TIMEOUT +
                HealthMeasurer.timeout(HealthKind.OXYGEN) < AutoOxygen.MAX_MILLIS,
        )
    }

    @Test fun `scatta all'ora e alla mezza`() {
        fun next(t: String) = Instant.ofEpochMilli(AutoOxygen.next(Instant.parse(t).toEpochMilli())).toString()
        assertEquals("2030-01-01T10:30:00Z", next("2030-01-01T10:00:00Z"))
        assertEquals("2030-01-01T11:00:00Z", next("2030-01-01T10:59:59Z"))
    }

    /** Dati inventati: tre misure singole, nessun valore automatico. */
    @Test fun `le misure salvate dall'app non si duplicano`() = runTest {
        val last = Instant.parse("2030-01-01T10:00:00Z")
        // L'orologio conta la propria ora locale come GMT+8.
        fun record(value: Int, hoursBefore: Long): ByteArray {
            val seconds = last.epochSecond - hoursBefore * 3600 - 8 * 3600
            return byteArrayOf(value.toByte()) + ByteArray(4) { (seconds shr (8 * it)).toByte() }
        }
        val reply = byteArrayOf(2, 3) + record(91, 2) + record(92, 1) + record(93, 0)
        val clock = Clock.fixed(last.plusSeconds(60), ZoneOffset.UTC)
        HistoryReader(
            { c, _ -> reply.takeIf { c == WatchCommand.SINGLE_RECORDS } }, { saved += it }, { it.timeMillis == last.toEpochMilli() },
        ).read(clock, setOf(HealthKind.OXYGEN))
        assertEquals(listOf(91, 92), saved.map { it.value })
    }
}
