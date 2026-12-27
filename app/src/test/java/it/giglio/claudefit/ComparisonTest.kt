package it.giglio.claudefit

import it.giglio.claudefit.domain.ComparePoint
import it.giglio.claudefit.domain.CompareSeries
import it.giglio.claudefit.domain.DaySummary
import it.giglio.claudefit.domain.HealthKind
import it.giglio.claudefit.domain.Measurement
import it.giglio.claudefit.domain.Period
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class ComparisonTest {
    private val zone = ZoneId.of("Europe/Rome")
    private val today = LocalDate.of(2026, 12, 27)
    private fun m(hour: Int, minute: Int, value: Int) =
        Measurement(HealthKind.STRESS, today.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli(), today, value)

    @Test fun `la giornata va da mezzanotte a mezzanotte e si interrompe senza dati`() {
        val s = CompareSeries.day(HealthKind.STRESS, listOf(m(0, 0, 40), m(0, 30, 50), m(12, 0, 61)), zone)
        assertEquals(listOf(2, 1), s.runs.map { it.size })
        assertEquals(listOf(0f, 0.5f), listOf(s.points.first().at, s.points.last().at))
        assertEquals(50, s.average)
        assertNull(CompareSeries.day(HealthKind.STRESS, emptyList(), zone).average)
    }

    @Test fun `lontano da una misura non mostra un valore`() {
        val s = CompareSeries.day(HealthKind.STRESS, listOf(m(12, 0, 61)), zone)
        val halfHour = 30f / 1440
        assertEquals(61, s.near(0.5f + halfHour / 2, halfHour)?.value)
        assertNull(s.near(0.6f, halfHour))
    }

    @Test fun `nella settimana ogni giorno sta nella sua colonna`() {
        val days = listOf(DaySummary(today, 60, 70, 90, 10), DaySummary(today.minusDays(6), 50, 60, 80, 10), DaySummary(today.minusDays(7), 1, 2, 3, 10))
        val s = CompareSeries.period(HealthKind.HEART_RATE, days, Period.WEEK, today)
        assertEquals(listOf(ComparePoint(0.5f / 7, 60, 50, 80), ComparePoint(6.5f / 7, 70, 60, 90)), s.points)
        assertEquals(65, s.average)
    }
}
