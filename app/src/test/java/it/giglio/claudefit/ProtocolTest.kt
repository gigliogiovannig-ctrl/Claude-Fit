package it.giglio.claudefit

import it.giglio.claudefit.protocol.*
import org.junit.Assert.*
import org.junit.Test

private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

class ProtocolTest {
    @Test fun `battito a 8 bit con contatto`() =
        assertEquals(HeartRate(72, Contact.DETECTED), HeartRateParser.parse(bytes(0x06, 72)))

    @Test fun `battito a 8 bit oltre 127 non diventa negativo`() =
        assertEquals(180, HeartRateParser.parse(bytes(0x06, 180))!!.bpm)

    @Test fun `battito a 16 bit little endian`() =
        assertEquals(HeartRate(0x012C, Contact.DETECTED), HeartRateParser.parse(bytes(0x07, 0x2C, 0x01)))

    @Test fun `contatto perso rende il valore non valido`() {
        val hr = HeartRateParser.parse(bytes(0x04, 80))!!
        assertEquals(Contact.LOST, hr.contact)
        assertFalse(hr.isValid)
    }

    @Test fun `contatto non supportato resta valido`() {
        for (flags in listOf(0x00, 0x02)) {
            val hr = HeartRateParser.parse(bytes(flags, 80))!!
            assertEquals(Contact.NOT_SUPPORTED, hr.contact)
            assertTrue(hr.isValid)
        }
    }

    @Test fun `zero bpm non e valido`() = assertFalse(HeartRateParser.parse(bytes(0x06, 0))!!.isValid)

    @Test fun `campi extra dopo il battito sono ignorati`() =
        assertEquals(65, HeartRateParser.parse(bytes(0x16, 65, 0x10, 0x04))!!.bpm)

    @Test fun `battito troncato`() {
        assertNull(HeartRateParser.parse(bytes()))
        assertNull(HeartRateParser.parse(bytes(0x06)))
        assertNull(HeartRateParser.parse(bytes(0x07, 72)))
    }

    /** Pacchetto reale di un orologio MOYOUNG-V2, dal README di eyadmkv/oraimo-watch6r. */
    @Test fun `attivita da cattura pubblicata`() = assertEquals(
        ActivitySnapshot(1625, 1186, 71),
        ActivityParser.parse(bytes(0x59, 0x06, 0x00, 0xA2, 0x04, 0x00, 0x47, 0x00, 0x00, 0x06, 0x00, 0x00)),
    )

    @Test fun `attivita usa tutti i 24 bit`() = assertEquals(
        ActivitySnapshot(0xFFFFFF, 0x010000, 0x80),
        ActivityParser.parse(bytes(0xFF, 0xFF, 0xFF, 0, 0, 1, 0x80, 0, 0)),
    )

    @Test fun `attivita troncata`() {
        for (n in 0..8) assertNull(ActivityParser.parse(ByteArray(n)))
    }

    @Test fun batteria() {
        assertEquals(0, BatteryParser.parse(bytes(0)))
        assertEquals(100, BatteryParser.parse(bytes(100)))
        assertNull(BatteryParser.parse(bytes(255)))
        assertNull(BatteryParser.parse(bytes()))
    }

    @Test fun esadecimale() = assertEquals("FE EA 05", bytes(0xFE, 0xEA, 5).toHex())
}

class CommandGuardTest {
    /** Se cambia, ogni byte nuovo va verificato su una fonte: vedi README. */
    @Test fun `i payload fissi della allowlist sono solo trova orologio, letture dello storico e misure a richiesta`() = assertEquals(
        listOf("61") + (0..7).map { "35 0$it" } + (0..7).map { "3C 0$it" } +
            (0..19).map { "3E %02X".format(it) } + listOf("2F", "8E") +
            listOf("AB 00", "AB 02", "B9 11 02", "B9 11 03 00", "B9 11 03 01", "32", "33 03", "33 04") +
            (0..6).map { "B6 01 0$it" } + (0..6).flatMap { d -> (0..3).map { "B6 02 0$d 0$it" } } +
            (0..6).map { "B6 07 0$it" } + "B6 0A 00" +
            listOf("6D 00", "6D FF", "6B 00", "6B FF", "B9 01 00 00"),
        WatchCommand.entries.filter { it.enabled }
            .flatMap { c -> c.payloads.map { p -> CommandGuard.frame(c.code, p).drop(4).toByteArray().toHex() } },
    )

    @Test fun `pacchetti di lettura come nelle fonti`() {
        assertEquals("FE EA 20 06 AB 02", CommandGuard.encode(WatchCommand.SINGLE_RECORDS, listOf(2)).toHex())
        assertEquals("FE EA 20 08 B9 11 03 01", CommandGuard.encode(WatchCommand.STRESS, listOf(0x11, 3, 1)).toHex())
        assertEquals("FE EA 10 06 35 00", CommandGuard.encode(WatchCommand.HEART_RATE_SLOTS, listOf(0), extended = false).toHex())
    }

    @Test fun `un payload fuori elenco non si puo codificare ne scrivere`() {
        // Altri B9 01 cambiano impostazioni; 35 08 e AB 01 non servono.
        for ((command, payload) in listOf(
            WatchCommand.MEASURE_STRESS to listOf(0x01, 0x01, 0x00),
            WatchCommand.MEASURE_HEART_RATE to listOf(0x01),
            WatchCommand.MEASURE_OXYGEN to emptyList(),
            WatchCommand.STRESS to emptyList(),
            WatchCommand.HEART_RATE_SLOTS to listOf(8),
            WatchCommand.SINGLE_RECORDS to listOf(1),
            WatchCommand.SLEEP_PAST to listOf(1),
            WatchCommand.SLEEP_LATEST to listOf(0),
            WatchCommand.WEEK to listOf(0, 1),
            WatchCommand.OXYGEN_TIMING to listOf(6),
            WatchCommand.OXYGEN_MINUTES to listOf(20),
            WatchCommand.WEEK to listOf(1, 7),
            WatchCommand.WEEK to listOf(7, 7),
            WatchCommand.WEEK to listOf(0x0A, 1),
        )) {
            assertThrows(IllegalStateException::class.java) { CommandGuard.encode(command, payload) }
            for (extended in listOf(true, false))
                assertFalse(CommandGuard.isWriteAllowed(0xFEE2, CommandGuard.frame(command.code, payload, extended)))
        }
    }

    @Test fun `i comandi attivi sono ammessi solo su FEE2`() {
        for (c in WatchCommand.entries.filter { it.enabled }) for (p in c.payloads) for (extended in listOf(true, false)) {
            val data = CommandGuard.encode(c, p, extended)
            assertTrue(CommandGuard.isWriteAllowed(0xFEE2, data))
            for (uuid in listOf(0xFEE1, 0xFEE3, 0xFEE5, 0xFEE6)) assertFalse(CommandGuard.isWriteAllowed(uuid, data))
        }
    }

    @Test fun `un comando non verificato non si puo codificare`() {
        for (c in WatchCommand.entries.filterNot { it.enabled })
            assertThrows(IllegalStateException::class.java) { CommandGuard.encode(c) }
    }

    @Test fun `un comando non verificato non si puo scrivere`() {
        for (c in WatchCommand.entries.filterNot { it.enabled })
            assertFalse(CommandGuard.isWriteAllowed(0xFEE2, CommandGuard.frame(c.code)))
    }

    @Test fun `nessuna scrittura fuori da FEE2`() {
        for (uuid in listOf(0xFEE1, 0xFEE3, 0xFEE4, 0xFEE5, 0xFEE6))
            for (code in 0..255) assertFalse(CommandGuard.isWriteAllowed(uuid, CommandGuard.frame(code)))
    }

    @Test fun `nessun altro comando su FEE2`() {
        // Senza payload: trova orologio, sonno dell'ultima notte e stato della misura automatica.
        for (code in 0..255) assertEquals(code in listOf(0x61, 0x32, 0x2F, 0x8E), CommandGuard.isWriteAllowed(0xFEE2, CommandGuard.frame(code)))
        assertFalse(CommandGuard.isWriteAllowed(0xFEE2, bytes()))
        assertFalse(CommandGuard.isWriteAllowed(0xFEE2, CommandGuard.frame(0x61) + bytes(0)))
    }

    @Test fun `intestazione V2 come da documentazione Gadgetbridge`() =
        assertEquals("FE EA 20 05 61", CommandGuard.encode(WatchCommand.FIND_WATCH).toHex())
}
