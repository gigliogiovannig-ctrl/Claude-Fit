package it.giglio.claudefit

import it.giglio.claudefit.data.HistoryReader
import it.giglio.claudefit.domain.HealthKind
import it.giglio.claudefit.domain.LinkItem
import it.giglio.claudefit.domain.NotificationRules
import it.giglio.claudefit.domain.RetryLimit
import it.giglio.claudefit.domain.WatchAudio
import it.giglio.claudefit.protocol.CommandGuard
import it.giglio.claudefit.protocol.WatchCommand
import it.giglio.claudefit.protocol.WatchMessage
import it.giglio.claudefit.protocol.toHex
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class WatchMessageTest {
    private fun text(payload: List<Int>) = payload.drop(1).map { it.toByte() }.toByteArray().decodeToString(throwOnInvalidSequence = true)

    @Test fun `pacchetti come nelle fonti`() {
        assertEquals(
            "FE EA 20 0A 41 08 41 3A 68 69",
            CommandGuard.encode(WatchCommand.SEND_MESSAGE, WatchMessage.message(LinkItem.WHATSAPP, "A", "hi")).toHex(),
        )
        assertEquals("FE EA 20 08 41 00 41 64", CommandGuard.encode(WatchCommand.SEND_MESSAGE, WatchMessage.incomingCall("Ad")).toHex())
        assertEquals("FE EA 10 06 41 FF", CommandGuard.encode(WatchCommand.SEND_MESSAGE, WatchMessage.callEnded, extended = false).toHex())
    }

    @Test fun `il mittente non contiene due punti e i caratteri di controllo spariscono`() =
        assertEquals("Gruppo; Anna:ciao a tutti", text(WatchMessage.message(LinkItem.SMS, "Gruppo: Anna", "ciao\u0000a tutti\t")))

    @Test fun `un testo lungo si taglia senza spezzare i caratteri`() {
        for (shift in 0..3) for (extended in listOf(true, false)) {
            val payload = WatchMessage.message(LinkItem.OTHER_APPS, "x".repeat(shift), "😀è".repeat(200))
            assertTrue(payload.size - 1 in WatchMessage.MAX_TEXT_BYTES - 3..WatchMessage.MAX_TEXT_BYTES)
            text(payload) // lancia se l'ultimo carattere è a metà
            val data = CommandGuard.encode(WatchCommand.SEND_MESSAGE, payload, extended)
            assertEquals(data.size, data[3].toInt() and 0xFF)
            assertTrue(CommandGuard.isWriteAllowed(0xFEE2, data))
            assertFalse(CommandGuard.isWriteAllowed(0xFEE6, data))
        }
    }

    @Test fun `testi vuoti restano inviabili`() {
        assertTrue(WatchMessage.isValid(WatchMessage.incomingCall("")))
        assertTrue(WatchMessage.isValid(WatchMessage.message(LinkItem.SMS, "", "")))
    }

    @Test fun `forme non previste sono bloccate`() {
        for (payload in listOf(emptyList(), listOf(1), listOf(12, 65), listOf(0xFF, 65), listOf(1) + List(241) { 65 })) {
            assertThrows(IllegalStateException::class.java) { CommandGuard.encode(WatchCommand.SEND_MESSAGE, payload) }
            assertFalse(CommandGuard.isWriteAllowed(0xFEE2, CommandGuard.frame(0x41, payload)))
        }
        // Lunghezza dichiarata diversa da quella reale.
        val data = CommandGuard.encode(WatchCommand.SEND_MESSAGE, WatchMessage.incomingCall("Anna"))
        assertFalse(CommandGuard.isWriteAllowed(0xFEE2, data + 65))
    }
}

class LinkRulesTest {
    @Test fun `ogni notifica finisce sotto la voce giusta`() {
        fun c(app: String, category: String? = null) = NotificationRules.classify(app, category, "com.google.android.apps.messaging")
        assertEquals(LinkItem.WHATSAPP, c("com.whatsapp", "msg"))
        assertEquals(LinkItem.CALLS, c("com.whatsapp", "call"))
        assertEquals(LinkItem.CALLS, c("com.android.server.telecom", "missed_call"))
        assertEquals(LinkItem.SMS, c("com.google.android.apps.messaging", "msg"))
        assertEquals(LinkItem.EMAIL, c("com.google.android.gm"))
        assertEquals(LinkItem.EMAIL, c("altra.posta", "email"))
        assertEquals(LinkItem.OTHER_APPS, c("com.example"))
        assertEquals(LinkItem.OTHER_APPS, NotificationRules.classify("com.example", null, null))
    }

    @Test fun `riconosce l'audio dell'orologio ma non le cuffie`() {
        for (name in listOf("P5", "p5 ", "P5_LE", "P5 Audio", "P5-BT")) assertTrue(name, WatchAudio.sameDevice("P5", name))
        for (name in listOf("P5 Pro", "P50", "Buds P5", "Soundcore", "")) assertFalse(name, WatchAudio.sameDevice("P5", name))
    }

    @Test fun `i tentativi ripetuti si fermano e poi riprendono`() {
        val limit = RetryLimit(max = 2, windowMillis = 1_000)
        assertEquals(listOf(true, true, false, true), listOf(0L, 500L, 900L, 1_000L).map(limit::allow))
    }

    @Test fun `l'audio parte scollegato e le misure collegate`() {
        assertFalse(LinkItem.MEDIA_AUDIO.defaultOn)
        assertFalse(LinkItem.CALL_AUDIO.defaultOn)
        assertTrue(LinkItem.HISTORY.all { it.defaultOn })
    }

    @Test fun `una misura deselezionata non viene chiesta all'orologio`() = runBlocking {
        val asked = mutableListOf<Pair<WatchCommand, List<Int>>>()
        HistoryReader({ c, p -> asked += c to p; null }, {}).read(wanted = setOf(HealthKind.OXYGEN))
        assertEquals(
            listOf(
                WatchCommand.WEEK to listOf(0x07, 0), WatchCommand.WEEK to listOf(0x0A, 0),
                WatchCommand.OXYGEN_SLOTS to listOf(0), WatchCommand.OXYGEN_MINUTES to listOf(0),
                WatchCommand.SINGLE_RECORDS to listOf(2), WatchCommand.OXYGEN_TIMING to emptyList(),
            ),
            asked,
        )
    }
}
