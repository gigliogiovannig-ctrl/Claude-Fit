package it.giglio.claudefit.ui

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private fun format(pattern: String, millis: Long) =
    DateTimeFormatter.ofPattern(pattern, Locale.ITALIAN).format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()))

fun dateTime(millis: Long): String = format("EEE d MMM yyyy, HH:mm", millis)
fun time(millis: Long): String = format("HH:mm:ss", millis)
/** Durata in ore e minuti, come "7 h 05 min". */
fun hoursMinutes(millis: Long): String {
    val minutes = (millis + 30_000) / 60_000
    return if (minutes < 60) "$minutes min" else "%d h %02d min".format(minutes / 60, minutes % 60)
}

/** Durata compatta per i riquadri stretti, come "7h 05m". */
fun shortHours(millis: Long): String {
    val minutes = (millis + 30_000) / 60_000
    return "%dh %02dm".format(minutes / 60, minutes % 60)
}

/** [wakeUp] è il giorno del risveglio. */
fun nightTitle(wakeUp: LocalDate): String {
    val evening = wakeUp.minusDays(1)
    val pattern = if (evening.month == wakeUp.month) "EEEE d" else "EEEE d MMMM"
    return "Tra ${DateTimeFormatter.ofPattern(pattern, Locale.ITALIAN).format(evening)} e ${longDate(wakeUp)}"
}

fun shortTime(millis: Long): String = format("HH:mm", millis)
fun longDate(date: LocalDate): String = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ITALIAN).format(date)
fun shortDate(date: LocalDate): String = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ITALIAN).format(date)
fun weekday(date: LocalDate): String = DateTimeFormatter.ofPattern("EEE", Locale.ITALIAN).format(date)
fun dayMonth(date: LocalDate): String = DateTimeFormatter.ofPattern("d/M", Locale.ITALIAN).format(date)
fun fileDate(millis: Long): String = format("yyyy-MM-dd_HH-mm-ss", millis)

fun duration(millis: Long): String {
    val s = (millis / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

fun distance(meters: Int): String =
    if (meters >= 1000) "%.2f km".format(Locale.ITALIAN, meters / 1000.0) else "$meters m"
