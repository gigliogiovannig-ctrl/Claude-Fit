package it.giglio.claudefit.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/** Un valore sul grafico di confronto. [at] è la posizione nel tempo, da 0 (inizio) a 1 (fine). */
data class ComparePoint(val at: Float, val value: Int, val low: Int = value, val high: Int = value)

/** Una misura del confronto: [runs] sono i tratti da unire con una linea. */
data class CompareSeries(val kind: HealthKind, val runs: List<List<ComparePoint>>, val average: Int?) {
    val points: List<ComparePoint> = runs.flatten()

    /** Il valore più vicino ad [at], solo se dista al massimo [tolerance]: altrimenti in quel momento non c'è una misura. */
    fun near(at: Float, tolerance: Float): ComparePoint? =
        points.minByOrNull { abs(it.at - at) }?.takeIf { abs(it.at - at) <= tolerance }

    companion object {
        private const val DAY_MINUTES = 24 * 60

        /** Misure di un giorno, da mezzanotte a mezzanotte. */
        fun day(kind: HealthKind, points: List<Measurement>, zone: ZoneId = ZoneId.systemDefault()): CompareSeries = CompareSeries(
            kind,
            HealthChart.split(points).map { run ->
                run.map {
                    val minute = Instant.ofEpochMilli(it.timeMillis).atZone(zone).toLocalTime().toSecondOfDay() / 60
                    ComparePoint(minute.toFloat() / DAY_MINUTES, it.value)
                }
            },
            if (points.isEmpty()) null else Math.round(points.map { it.value }.average()).toInt(),
        )

        /** Un punto per giorno, al centro della sua colonna: media con minimo e massimo. */
        fun period(kind: HealthKind, days: List<DaySummary>, period: Period, today: LocalDate): CompareSeries {
            val shown = days.filter { period.contains(it.date, today) }.sortedBy { it.date }
            return CompareSeries(
                kind,
                shown.map {
                    val index = ChronoUnit.DAYS.between(period.first(today), it.date)
                    listOf(ComparePoint((index + 0.5f) / period.days, it.average, it.min, it.max))
                },
                PeriodStats.of(shown)?.average,
            )
        }
    }
}
