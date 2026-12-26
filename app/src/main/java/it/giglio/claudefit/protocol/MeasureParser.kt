package it.giglio.claudefit.protocol

import it.giglio.claudefit.domain.HealthKind

/** Risultato di una misura chiesta dal telefono. */
object MeasureParser {
    private const val STRESS_REPLY_GROUP = 0x11

    /** @return null se il pacchetto non è il risultato di [kind] o non contiene una misura (di solito 0 o FF). */
    fun parse(kind: HealthKind, packet: WatchPacket): Int? {
        val data = packet.payload
        val command = kind.measureCommand
        if (packet.command != command.code) return null
        val value = when (command) {
            WatchCommand.MEASURE_STRESS ->
                if (data.size >= 3 && data.u8(0) == STRESS_REPLY_GROUP && data.u8(1) == 0) data.u8(2) else return null
            else -> if (data.isNotEmpty()) data.u8(0) else return null
        }
        return value.takeIf { it in kind.valid }
    }
}

val HealthKind.measureCommand: WatchCommand
    get() = when (this) {
        HealthKind.HEART_RATE -> WatchCommand.MEASURE_HEART_RATE
        HealthKind.OXYGEN -> WatchCommand.MEASURE_OXYGEN
        HealthKind.STRESS -> WatchCommand.MEASURE_STRESS
    }
