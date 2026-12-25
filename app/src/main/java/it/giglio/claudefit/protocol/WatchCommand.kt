package it.giglio.claudefit.protocol

/**
 * Allowlist completa dei comandi che l'app può inviare. Non esiste un modo per inviare altro.
 *
 * [enabled] va messo a true solo quando OGNI byte del pacchetto è verificato su una fonte
 * o su una cattura del traffico dell'app ufficiale.
 */
enum class WatchCommand(val code: Int, val enabled: Boolean) {
    /**
     * 0x61 = "find device" secondo più fonti indipendenti. Non è però confermato, sul sorgente
     * di Gadgetbridge, che il payload sia vuoto: resta disattivato.
     */
    FIND_WATCH(0x61, enabled = false),
}

object CommandGuard {
    const val WRITABLE_CHARACTERISTIC = 0xFEE2

    /** Pacchetto MOYOUNG-V2: FE EA, 0x20 + byte alto della lunghezza, byte basso, comando. */
    internal fun frame(code: Int): ByteArray {
        val length = 5 // intestazione (4) + comando (1); i comandi ammessi non hanno payload
        return byteArrayOf(0xFE.toByte(), 0xEA.toByte(), (0x20 + (length shr 8)).toByte(), length.toByte(), code.toByte())
    }

    /** @throws IllegalStateException se il comando non è verificato. */
    fun encode(command: WatchCommand): ByteArray {
        check(command.enabled) { "Comando ${command.name} non verificato: invio bloccato" }
        return frame(command.code)
    }

    /** Ultimo controllo prima della scrittura GATT: solo FEE2, solo pacchetti di comandi attivi. */
    fun isWriteAllowed(
        characteristic: Int,
        data: ByteArray,
        commands: List<WatchCommand> = WatchCommand.entries,
    ): Boolean = characteristic == WRITABLE_CHARACTERISTIC &&
        commands.any { it.enabled && frame(it.code).contentEquals(data) }
}
