package it.giglio.claudefit.domain

import java.time.LocalDate

enum class SleepStage { AWAKE, REM, LIGHT, DEEP }

data class SleepPhase(val stage: SleepStage, val start: Long, val end: Long) {
    val millis get() = end - start
}

/**
 * Una notte di sonno. [date] è il giorno del risveglio.
 * [open]: l'orologio non ha ancora registrato il risveglio, quindi l'ultima fase non ha una fine e non è contata.
 */
data class SleepNight(val date: LocalDate, val phases: List<SleepPhase>, val open: Boolean) {
    val start get() = phases.first().start
    val end get() = phases.last().end

    /** Tempo dormito, esclusi i risvegli. */
    val asleep get() = phases.filter { it.stage != SleepStage.AWAKE }.sumOf { it.millis }

    fun total(stage: SleepStage) = phases.filter { it.stage == stage }.sumOf { it.millis }

    companion object {
        /**
         * L'orologio registra solo l'inizio di ogni fase: ciascuna finisce dove comincia la successiva.
         * La veglia prima di addormentarsi e dopo l'ultimo risveglio non fa parte della notte.
         * @return null se non c'è nessuna fase di sonno completa.
         */
        fun of(date: LocalDate, starts: List<Pair<Long, SleepStage>>): SleepNight? {
            val ordered = starts.sortedBy { it.first }
            val phases = mutableListOf<SleepPhase>()
            for ((current, next) in ordered.zipWithNext()) {
                if (current.first == next.first) continue
                val previous = phases.lastOrNull()
                if (previous?.stage == current.second) phases[phases.lastIndex] = previous.copy(end = next.first)
                else phases += SleepPhase(current.second, current.first, next.first)
            }
            val open = ordered.lastOrNull()?.second.let { it != null && it != SleepStage.AWAKE }
            val night = phases.dropWhile { it.stage == SleepStage.AWAKE }
                .let { if (open) it else it.dropLastWhile { p -> p.stage == SleepStage.AWAKE } }
            return if (night.isEmpty()) null else SleepNight(date, night, open)
        }
    }
}
