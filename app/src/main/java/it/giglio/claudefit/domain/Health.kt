package it.giglio.claudefit.domain

import java.time.LocalDate

/** [valid]: fuori da questo intervallo l'orologio non ha una misura (di solito manda 0). */
enum class HealthKind(val valid: IntRange) {
    HEART_RATE(30..220),
    OXYGEN(70..100),
    STRESS(1..100),
}

data class Measurement(val kind: HealthKind, val timeMillis: Long, val date: LocalDate, val value: Int)

data class DaySummary(val date: LocalDate, val min: Int, val average: Int, val max: Int, val count: Int)

/** Giorni mostrati, oggi compreso. */
enum class Period(val days: Int) {
    WEEK(7),
    MONTH(30);

    fun first(today: LocalDate): LocalDate = today.minusDays(days - 1L)
    fun contains(date: LocalDate, today: LocalDate): Boolean = date >= first(today) && date <= today
}

data class PeriodStats(val min: Int, val average: Int, val max: Int) {
    companion object {
        /** La media pesa ogni giorno per il numero delle sue misure. */
        fun of(days: List<DaySummary>): PeriodStats? {
            if (days.isEmpty()) return null
            val average = days.sumOf { it.average.toDouble() * it.count } / days.sumOf { it.count }
            return PeriodStats(days.minOf { it.min }, Math.round(average).toInt(), days.maxOf { it.max })
        }
    }
}

object HealthChart {
    private const val MAX_GAP_MILLIS = 60 * 60_000L

    /** Valori segnati sull'asse verticale; il primo e l'ultimo sono i limiti del grafico. */
    fun axis(kind: HealthKind, min: Int, max: Int): IntProgression = when (kind) {
        HealthKind.STRESS -> 0..100 step 25
        HealthKind.OXYGEN -> if (min >= 90) 90..100 step 2 else 70..100 step 10
        HealthKind.HEART_RATE -> {
            val low = (min - 5) / 20 * 20
            low..((max + 24) / 20 * 20).coerceAtLeast(low + 40) step 20
        }
    }

    /** Tratti continui: niente linea dove mancano dati per più di un'ora. */
    fun split(points: List<Measurement>): List<List<Measurement>> {
        val result = mutableListOf<MutableList<Measurement>>()
        for (point in points) {
            val previous = result.lastOrNull()?.last()
            if (previous == null || point.timeMillis - previous.timeMillis > MAX_GAP_MILLIS) result += mutableListOf<Measurement>()
            result.last() += point
        }
        return result
    }
}
