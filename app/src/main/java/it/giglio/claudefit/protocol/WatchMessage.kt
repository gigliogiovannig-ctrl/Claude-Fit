package it.giglio.claudefit.protocol

import it.giglio.claudefit.domain.LinkItem

/** Payload del comando 0x41: tipo, poi testo UTF-8 "mittente:messaggio". Fonti nel README. */
object WatchMessage {
    private const val CALL = 0
    private const val OTHER = 11
    private const val CALL_ENDED = 0xFF
    private const val MAX_SENDER = 32

    /** Così il pacchetto resta sotto i 256 byte e la lunghezza sta in un byte con ogni MTU. */
    const val MAX_TEXT_BYTES = 240

    val callEnded: List<Int> = listOf(CALL_ENDED)

    fun incomingCall(caller: String): List<Int> = build(CALL, clean(caller).ifEmpty { "Chiamata" })

    fun message(item: LinkItem, sender: String, text: String): List<Int> {
        val type = when (item) {
            LinkItem.SMS -> 1
            LinkItem.FACEBOOK -> 4
            LinkItem.INSTAGRAM -> 6
            LinkItem.WHATSAPP -> 8
            else -> OTHER
        }
        // L'orologio divide al primo ":": nel mittente non ce ne devono essere.
        val from = clean(sender).take(MAX_SENDER).replace(':', ';')
        return build(type, "$from:${clean(text).ifEmpty { " " }}")
    }

    /** Forma ammessa dall'allowlist: fine chiamata, oppure un tipo noto con un testo non vuoto e non troppo lungo. */
    fun isValid(payload: List<Int>): Boolean =
        payload == callEnded || (payload.firstOrNull() in CALL..OTHER && payload.size in 2..MAX_TEXT_BYTES + 1)

    private fun clean(text: String) =
        text.map { if (it.isISOControl() && it != '\n') ' ' else it }.joinToString("").trim()

    private fun build(type: Int, text: String): List<Int> {
        val bytes = text.toByteArray()
        var end = minOf(bytes.size, MAX_TEXT_BYTES)
        // Non tagliare a metà un carattere UTF-8: i byte di continuazione sono 10xxxxxx.
        while (end < bytes.size && bytes[end].toInt() and 0xC0 == 0x80) end--
        return listOf(type) + (0 until end).map { bytes.u8(it) }
    }
}
