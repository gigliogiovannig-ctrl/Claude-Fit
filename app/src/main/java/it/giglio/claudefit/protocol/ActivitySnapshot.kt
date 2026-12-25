package it.giglio.claudefit.protocol

data class ActivitySnapshot(val steps: Int, val distanceMeters: Int, val caloriesKcal: Int)

/**
 * FEE1: tre interi little-endian a 24 bit (passi, metri, kcal).
 * Alcuni modelli aggiungono byte di significato ignoto, qui ignorati. Fonti nel README.
 */
object ActivityParser {
    fun parse(data: ByteArray): ActivitySnapshot? {
        if (data.size < 9) return null
        return ActivitySnapshot(data.u24le(0), data.u24le(3), data.u24le(6))
    }
}

/** Battery Level 0x2A19 (specifica Bluetooth SIG): un byte, 0-100. */
object BatteryParser {
    fun parse(data: ByteArray): Int? = data.firstOrNull()?.let { it.toInt() and 0xFF }?.takeIf { it <= 100 }
}
