package com.noop.analytics

import java.time.LocalDate

/**
 * Viva Age: an age from nine habits, the way the reference app's healthspan age is built (its rules as
 * stated by its own help pages, reimplemented here; no curve of its is published). Each metric's six-month
 * average adds years when it falls short of a benchmark and, where more keeps lowering all-cause
 * mortality, takes years off past it up to a cap. The age is the real age plus the nine impacts; a metric
 * with no data is left out. Pace of Aging projects the last 30 days six months ahead.
 *
 * shortcut: benchmarks follow the reference app's stated targets; slopes and caps are provisional, set so
 * four weekly breakdowns captured from it on one wearer reproduce its ages within 0.2 years (0.4 on the fourth
 * before it was fitted). Refit on more captures.
 */
object VivaAge {
    /** Nights with a sleep in the last 30 days before an age is shown, as the reference app requires. */
    const val MIN_NIGHTS = 21

    /** The reference app's VO2 max benchmark sits this far under an ordinary peer's (two captures of one wearer). */
    const val VO2_PEER_OFFSET = 5.2

    /** Pace of Aging per year of age the last 30 days' habits add (four captures, all within 0.1). */
    const val PACE_PER_YEAR = 0.29

    enum class Group { SLEEP, STRAIN, FITNESS }

    /**
     * One metric's impact curve: [benchmark] in its own unit, [cost] years per unit short of it, [credit]
     * years per unit past it (0 = never green), capped at [maxCredit] years taken off and [maxCost] added.
     * [moreIsBetter] false flips the direction (resting heart rate).
     */
    enum class Metric(
        val group: Group, val unit: String, val benchmark: Double, val cost: Double, val credit: Double,
        val maxCredit: Double, val maxCost: Double, val moreIsBetter: Boolean = true,
    ) {
        SLEEP_CONSISTENCY(Group.SLEEP, "%", 72.0, 0.07, 0.02, 0.3, 3.0),
        SLEEP_HOURS(Group.SLEEP, "h", 7.2, 0.35, 0.3, 0.2, 2.0),
        ZONES_1_3(Group.STRAIN, "h/week", 1.65, 0.65, 0.3, 0.5, 1.5),
        ZONES_4_5(Group.STRAIN, "h/week", 0.25, 0.4, 0.5, 0.5, 0.5),
        STRENGTH(Group.STRAIN, "h/week", 0.68, 2.0, 2.0, 1.5, 1.5),
        STEPS(Group.STRAIN, "steps", 7700.0, 0.0005, 0.0001, 0.5, 4.0),
        VO2_MAX(Group.FITNESS, "ml/kg/min", Double.NaN, 0.3, 0.3, 2.0, 3.0),
        RESTING_HR(Group.FITNESS, "bpm", 60.0, 0.1, 0.1, 1.0, 2.0, moreIsBetter = false),
        LEAN_MASS(Group.FITNESS, "%", Double.NaN, 0.07, 0.0, 0.0, 1.0),
    }

    /** The benchmark for [m] at [age] and [sex]: VO2 max against an ordinary peer's, lean mass by sex. */
    fun benchmark(m: Metric, age: Double, sex: String): Double = when (m) {
        // An ordinary peer (body-mass index 25, resting heart rate 65, average activity) less [VO2_PEER_OFFSET].
        Metric.VO2_MAX -> FitnessAgeEngine.estimateVO2maxFromBmi(age, sex, 25.0, FitnessAgeEngine.restingHRReference, FitnessAgeEngine.paiReference) - VO2_PEER_OFFSET
        Metric.LEAN_MASS -> if (sex.lowercase() == "female") 70.0 else 80.0
        else -> m.benchmark
    }

    /** Years [value] of [m] adds (positive) or takes off (negative). */
    fun impact(m: Metric, value: Double, age: Double, sex: String): Double {
        val gap = (value - benchmark(m, age, sex)) * if (m.moreIsBetter) 1.0 else -1.0
        return if (gap < 0) minOf(-gap * m.cost, m.maxCost) else -minOf(gap * m.credit, m.maxCredit)
    }

    /** Per-metric averages over a window; null where the window holds no data for that metric. */
    data class Averages(val values: Map<Metric, Double>)

    /** One day's inputs. Zone and strength minutes are that day's logged-activity time. */
    data class Day(
        val date: LocalDate,
        val sleepHours: Double? = null, val consistencyPct: Double? = null, val steps: Double? = null,
        val zone13Min: Double? = null, val zone45Min: Double? = null, val strengthMin: Double? = null,
        val vo2: Double? = null, val restingHr: Double? = null, val leanPct: Double? = null,
    )

    /**
     * Averages over the [days] from [from] to [to] inclusive: daily means, except the weekly metrics,
     * which are the minutes summed and spread over the weeks the strap was worn (days with any reading).
     */
    fun averages(days: List<Day>, from: LocalDate, to: LocalDate): Averages {
        val window = days.filter { it.date in from..to }
        val wornWeeks = window.size / 7.0
        fun mean(pick: (Day) -> Double?) = window.mapNotNull(pick).takeIf { it.isNotEmpty() }?.average()
        fun weekly(pick: (Day) -> Double?) = if (wornWeeks <= 0.0) null else window.sumOf { pick(it) ?: 0.0 } / 60.0 / wornWeeks
        return Averages(
            mapOf(
                Metric.SLEEP_CONSISTENCY to mean { it.consistencyPct }, Metric.SLEEP_HOURS to mean { it.sleepHours },
                Metric.ZONES_1_3 to weekly { it.zone13Min }, Metric.ZONES_4_5 to weekly { it.zone45Min },
                Metric.STRENGTH to weekly { it.strengthMin }, Metric.STEPS to mean { it.steps },
                Metric.VO2_MAX to mean { it.vo2 }, Metric.RESTING_HR to mean { it.restingHr }, Metric.LEAN_MASS to mean { it.leanPct },
            ).filterValues { it != null }.mapValues { it.value!! },
        )
    }

    /** Each metric's impact over [averages], in [Metric] order; missing metrics are left out. */
    fun impacts(averages: Averages, age: Double, sex: String): Map<Metric, Double> =
        Metric.entries.mapNotNull { m -> averages.values[m]?.let { m to impact(m, it, age, sex) } }.toMap()

    data class Result(
        val age: Double, val realAge: Double, val pace: Double,
        val sixMonth: Averages, val thirtyDay: Averages, val impacts: Map<Metric, Double>,
    )

    /**
     * Viva Age on [asOf] for a wearer of [realAge] and [sex], or null with fewer than [MIN_NIGHTS] slept
     * nights in the 30 days to it. Pace of Aging: 1 + [PACE_PER_YEAR] x the years the last 30 days' averages add,
     * -1 to 3; it tracks how far recent habits sit from the benchmarks, not whether they improved.
     */
    fun compute(days: List<Day>, asOf: LocalDate, realAge: Double, sex: String): Result? {
        val thirtyFrom = asOf.minusDays(29)
        if (days.count { it.date in thirtyFrom..asOf && (it.sleepHours ?: 0.0) > 0.0 } < MIN_NIGHTS) return null
        val six = averages(days, asOf.minusDays(182), asOf)
        val thirty = averages(days, thirtyFrom, asOf)
        val sixImpacts = impacts(six, realAge, sex)
        val thirtyImpacts = impacts(thirty, realAge, sex)
        val pace = (1.0 + PACE_PER_YEAR * thirtyImpacts.values.sum()).coerceIn(-1.0, 3.0)
        return Result(realAge + sixImpacts.values.sum(), realAge, pace, six, thirty, sixImpacts)
    }
}
