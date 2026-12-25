package it.giglio.claudefit.protocol

enum class Contact { NOT_SUPPORTED, LOST, DETECTED }

data class HeartRate(val bpm: Int, val contact: Contact) {
    /** Un valore 0 o misurato senza contatto non è un battito utilizzabile. */
    val isValid: Boolean get() = bpm > 0 && contact != Contact.LOST
}

/** Heart Rate Measurement 0x2A37 (specifica Bluetooth SIG). */
object HeartRateParser {
    fun parse(data: ByteArray): HeartRate? {
        if (data.isEmpty()) return null
        val flags = data.u8(0)
        val wide = flags and 0x01 != 0
        if (data.size < if (wide) 3 else 2) return null
        val bpm = if (wide) data.u8(1) or (data.u8(2) shl 8) else data.u8(1)
        val contact = when ((flags shr 1) and 0x03) {
            2 -> Contact.LOST
            3 -> Contact.DETECTED
            else -> Contact.NOT_SUPPORTED
        }
        return HeartRate(bpm, contact)
    }
}
