package it.giglio.claudefit.protocol

/**
 * Allowlist completa dei comandi che l'app può inviare, con i soli payload ammessi.
 * Non esiste un modo per inviare altro.
 *
 * [enabled] va messo a true solo quando OGNI byte del pacchetto è verificato su una fonte
 * o su una cattura del traffico dell'app ufficiale. Fonti nel README.
 *
 * I comandi attivi leggono lo storico, mostrano una notifica, oppure avviano e fermano una misura (MEASURE_*),
 * che parte solo quando l'utente preme "Misura ora". Nessuno cambia impostazioni.
 */
enum class WatchCommand(
    val code: Int,
    val enabled: Boolean,
    val payloads: List<List<Int>> = listOf(emptyList()),
) {
    /**
     * 0x61 = "find device" secondo più fonti indipendenti. Non è però confermato, sul sorgente
     * di Gadgetbridge, che il payload sia vuoto: resta disattivato.
     */
    FIND_WATCH(0x61, enabled = false),

    /** Battito automatico ogni 5 minuti: blocchi di 6 ore, 0-3 oggi e 4-7 ieri. */
    HEART_RATE_SLOTS(0x35, enabled = true, payloads = (0..7).map { listOf(it) }),

    /** Saturazione automatica, stessa struttura del battito. */
    OXYGEN_SLOTS(0x3C, enabled = true, payloads = (0..7).map { listOf(it) }),

    /** Saturazione delle ultime 24 ore, un valore al minuto: 20 blocchi da 72 minuti. */
    OXYGEN_MINUTES(0x3E, enabled = true, payloads = (0..19).map { listOf(it) }),

    /** Chiede se la misura automatica del battito è attiva. Il comando che la cambia (0x1F) non è in elenco. */
    HEART_RATE_TIMING(0x2F, enabled = true),

    /** Chiede se la misura automatica della saturazione è attiva. Il comando che la cambia (0x7E) non è in elenco. */
    OXYGEN_TIMING(0x8E, enabled = true),

    /** Ultime misure singole con data e ora: 0x00 battito, 0x02 saturazione. */
    SINGLE_RECORDS(0xAB, enabled = true, payloads = listOf(listOf(0x00), listOf(0x02))),

    /** Gruppo 0x11 = lettura dello stress: 0x02 ultime misure, 0x03 valori automatici di oggi (0) o ieri (1). */
    STRESS(0xB9, enabled = true, payloads = listOf(listOf(0x11, 0x02), listOf(0x11, 0x03, 0), listOf(0x11, 0x03, 1))),

    /** Fasi del sonno dell'ultima notte. */
    SLEEP_LATEST(0x32, enabled = true),

    /** Notti precedenti: 3 la scorsa, 4 quella prima. Con 1 e 2 lo stesso comando dà i passi: non serve. */
    SLEEP_PAST(0x33, enabled = true, payloads = listOf(listOf(3), listOf(4))),

    /**
     * Archivio di 7 giorni dei modelli recenti, con 0 = oggi: `01 giorno` sonno, `02 giorno blocco` battito
     * ogni 5 minuti in blocchi di 6 ore, `07 giorno` saturazione ogni 30 minuti, `0A 0` saturazione di tutto oggi.
     * Con 0x00 darebbe i passi: non serve.
     */
    WEEK(0xB6, enabled = true, payloads = (0..6).map { listOf(0x01, it) } +
        (0..6).flatMap { day -> (0..3).map { listOf(0x02, day, it) } } +
        (0..6).map { listOf(0x07, it) } + listOf(listOf(0x0A, 0))),

    /** Misura del battito: 0x00 avvia, 0xFF ferma. Il primo payload di ogni MEASURE_* è l'avvio. */
    MEASURE_HEART_RATE(0x6D, enabled = true, payloads = listOf(listOf(0x00), listOf(0xFF))),

    /** Misura della saturazione: 0x00 avvia, 0xFF ferma. */
    MEASURE_OXYGEN(0x6B, enabled = true, payloads = listOf(listOf(0x00), listOf(0xFF))),

    /** Misura dello stress: gruppo 0x01, sottocomando 0x00, 0x00 = avvia. Risponde nel gruppo 0x11. */
    MEASURE_STRESS(0xB9, enabled = true, payloads = listOf(listOf(0x01, 0x00, 0x00))),

    /** Mostra una notifica o una chiamata. Il testo è libero, quindi vale la forma controllata da [WatchMessage]. */
    SEND_MESSAGE(0x41, enabled = true, payloads = emptyList()) {
        override fun accepts(payload: List<Int>) = WatchMessage.isValid(payload)
    };

    open fun accepts(payload: List<Int>): Boolean = payload in payloads
}

object CommandGuard {
    const val WRITABLE_CHARACTERISTIC = 0xFEE2

    /**
     * Pacchetto MOYOUNG-V2: FE EA, byte alto della lunghezza, byte basso, comando, payload.
     * Il byte alto parte da 0x20 se è stato negoziato un MTU più grande ([extended]), altrimenti è 0x10.
     */
    internal fun frame(code: Int, payload: List<Int> = emptyList(), extended: Boolean = true): ByteArray {
        val length = 5 + payload.size // intestazione (4) + comando (1) + payload
        val high = if (extended) 0x20 + (length shr 8) else 0x10
        return (listOf(0xFE, 0xEA, high, length and 0xFF, code) + payload).map { it.toByte() }.toByteArray()
    }

    /** @throws IllegalStateException se il comando non è verificato o il payload non è in elenco. */
    fun encode(command: WatchCommand, payload: List<Int> = emptyList(), extended: Boolean = true): ByteArray {
        check(command.enabled) { "Comando ${command.name} non verificato: invio bloccato" }
        check(command.accepts(payload)) { "Payload non previsto per ${command.name}: invio bloccato" }
        return frame(command.code, payload, extended)
    }

    /** Ultimo controllo prima della scrittura GATT: solo FEE2, solo pacchetti di comandi attivi. */
    fun isWriteAllowed(
        characteristic: Int,
        data: ByteArray,
        commands: List<WatchCommand> = WatchCommand.entries,
    ): Boolean {
        if (characteristic != WRITABLE_CHARACTERISTIC || data.size < 5) return false
        val payload = (5 until data.size).map { data.u8(it) }
        return commands.any { command ->
            command.enabled && command.code == data.u8(4) && command.accepts(payload) &&
                (frame(command.code, payload, extended = true).contentEquals(data) ||
                    frame(command.code, payload, extended = false).contentEquals(data))
        }
    }
}
