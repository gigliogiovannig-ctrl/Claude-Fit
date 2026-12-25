package it.giglio.claudefit

import it.giglio.claudefit.domain.*
import it.giglio.claudefit.protocol.Contact
import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneOffset

class DomainTest {
    private fun s(t: Long, bpm: Int, c: Contact = Contact.DETECTED) = HeartSample(t, bpm, c)

    @Test fun `statistiche escludono i campioni senza contatto`() = assertEquals(
        HeartStats(60, 71, 81),
        HeartStats.of(listOf(s(0, 60), s(1, 200, Contact.LOST), s(2, 0), s(3, 81))),
    )

    @Test fun `statistiche senza dati validi`() {
        assertNull(HeartStats.of(emptyList()))
        assertNull(HeartStats.of(listOf(s(0, 90, Contact.LOST))))
    }

    @Test fun `il grafico si interrompe su contatto perso e buchi`() {
        val parts = ChartSegments.split(
            listOf(s(0, 60), s(2_000, 61), s(4_000, 0, Contact.LOST), s(6_000, 62), s(30_000, 63)),
        )
        assertEquals(listOf(2, 1, 1), parts.map { it.size })
    }

    @Test fun csv() = assertEquals(
        "data_ora,secondi,bpm,contatto,valido\r\n" +
            "1970-01-01T00:00:01.000Z,0.0,70,si,si\r\n" +
            "1970-01-01T00:00:03.500Z,2.5,0,no,no\r\n",
        SessionCsv.build(1_000, listOf(s(1_000, 70), s(3_500, 0, Contact.LOST)), ZoneOffset.UTC),
    )
}
