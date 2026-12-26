package it.giglio.claudefit.protocol

class WatchPacket(val command: Int, val payload: ByteArray) {
    /** La risposta a una lettura ripete comando e payload della richiesta prima dei propri dati. */
    fun answers(code: Int, request: List<Int>): Boolean =
        command == code && payload.size >= request.size && request.indices.all { payload.u8(it) == request[it] }
}

/** Ricompone i pacchetti FEE3: una risposta lunga arriva divisa in più notifiche. */
class PacketAssembler {
    private var buffer = ByteArray(0)

    fun feed(fragment: ByteArray): List<WatchPacket> {
        // Un'intestazione valida a inizio notifica apre un pacchetto nuovo: quello rimasto a metà è perso.
        buffer = if (declaredLength(fragment) != null) fragment else buffer + fragment
        val packets = mutableListOf<WatchPacket>()
        while (buffer.size >= HEADER) {
            val length = declaredLength(buffer)
            if (length == null) {
                buffer = buffer.copyOfRange(1, buffer.size)
                continue
            }
            if (buffer.size < length) break
            packets += WatchPacket(buffer.u8(4), buffer.copyOfRange(HEADER, length))
            buffer = buffer.copyOfRange(length, buffer.size)
        }
        return packets
    }

    private fun declaredLength(data: ByteArray): Int? {
        if (data.size < HEADER || data.u8(0) != 0xFE || data.u8(1) != 0xEA) return null
        val high = when (val flag = data.u8(2)) {
            0x10 -> 0
            in 0x20..0x27 -> flag - 0x20
            else -> return null
        }
        return ((high shl 8) or data.u8(3)).takeIf { it >= HEADER }
    }

    private companion object {
        const val HEADER = 5
    }
}
