package com.noop.analytics

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Viva: Recovery as the reference app scores it, from tonight's HRV against the wearer's own recent HRV,
 * Sleep Performance and bed-time consistency:
 *
 *   recovery = 100 / (1 + e^-z), z = c + H + S, with
 *   H from a = ln(HRV / median of the last 7 nights), b = ln(HRV / median of the last 30 nights) and
 *   v = standard deviation of ln(HRV) over those 30 nights.
 *
 * Structure and constants from github.com/majcheradam/whoop-formulas (MIT), fitted on 660 cycles of
 * one wearer and checked there only on nights after the ones it was fitted on. Used unchanged on this
 * wearer's 14 scoreable nights it read 4.7 points off the reference app, where the z-score Charge read 7.4.
 */
object VivaRecovery {
    /** Earlier nights with an HRV needed before a score; under it the caller keeps its own. */
    const val MIN_NIGHTS = 10

    /**
     * Recovery 0-100, or null with fewer than [MIN_NIGHTS] usable earlier nights. [pastHrv] is the HRV of
     * the nights before tonight, oldest first (the last 30 are used); [sleepPerf] and [consistencyPct]
     * are percent, a null or zero consistency counting as 80.
     */
    fun score(hrv: Double, pastHrv: List<Double>, sleepPerf: Double, consistencyPct: Double?): Double? {
        val past = pastHrv.filter { it > 0.0 }.takeLast(30).map(::ln)
        if (hrv <= 0.0 || past.size < MIN_NIGHTS) return null
        val tonight = ln(hrv)
        val vs7 = tonight - median(past.takeLast(7))
        val vs30 = tonight - median(past)
        val mean = past.average()
        val variability = max(sqrt(past.sumOf { (it - mean) * (it - mean) } / (past.size - 1)), 1e-3)
        val sleep = (sleepPerf - 75.0) / 10.0
        val consistency = consistencyPct?.takeIf { it > 0.0 } ?: 80.0
        val z = 0.630701 +
            2.959245 * vs7 + 5.13287 * vs7 * vs7 +
            3.871758 * vs30 * vs30 + 0.512569 * vs30 / variability -
            1.217057 * max(vs30 - vs7, 0.0) -       // the 7-night median sitting under the 30-night one
            0.62106 * ln(variability / 0.15) +
            0.196624 * sleep + 0.197666 * min(sleep + 1.0, 0.0) -
            0.119744 * (consistency - 60.0) / 20.0
        return 100.0 / (1.0 + exp(-z))
    }

    private fun median(values: List<Double>): Double {
        val s = values.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2.0
    }
}
