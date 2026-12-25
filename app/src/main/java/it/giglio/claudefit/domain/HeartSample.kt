package it.giglio.claudefit.domain

import it.giglio.claudefit.protocol.Contact
import it.giglio.claudefit.protocol.HeartRate
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class HeartSample(val timeMillis: Long, val bpm: Int, val contact: Contact) {
    val isValid: Boolean get() = HeartRate(bpm, contact).isValid
}

data class HeartStats(val min: Int, val average: Int, val max: Int) {
    companion object {
        /** Solo campioni validi; null se non ce n'è nessuno. */
        fun of(samples: List<HeartSample>): HeartStats? {
            val values = samples.filter { it.isValid }.map { it.bpm }
            if (values.isEmpty()) return null
            return HeartStats(values.min(), Math.round(values.average()).toInt(), values.max())
        }
    }
}

object ChartSegments {
    /** Divide i campioni in tratti continui: niente linea dove il contatto o il segnale è mancato. */
    fun split(samples: List<HeartSample>, maxGapMillis: Long = 10_000): List<List<HeartSample>> {
        val result = mutableListOf<MutableList<HeartSample>>()
        var last: HeartSample? = null
        for (sample in samples) {
            if (!sample.isValid) {
                last = null
                continue
            }
            val previous = last
            if (previous == null || sample.timeMillis - previous.timeMillis > maxGapMillis) result += mutableListOf<HeartSample>()
            result.last() += sample
            last = sample
        }
        return result
    }
}

object SessionCsv {
    private val timeFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSXXX")

    fun build(startMillis: Long, samples: List<HeartSample>, zone: ZoneId = ZoneId.systemDefault()): String = buildString {
        append("data_ora,secondi,bpm,contatto,valido\r\n")
        for (s in samples) {
            val time = Instant.ofEpochMilli(s.timeMillis).atZone(zone).format(timeFormat)
            val seconds = "%.1f".format(java.util.Locale.ROOT, (s.timeMillis - startMillis) / 1000.0)
            val contact = when (s.contact) {
                Contact.DETECTED -> "si"
                Contact.LOST -> "no"
                Contact.NOT_SUPPORTED -> "non_disponibile"
            }
            append("$time,$seconds,${s.bpm},$contact,${if (s.isValid) "si" else "no"}\r\n")
        }
    }
}
