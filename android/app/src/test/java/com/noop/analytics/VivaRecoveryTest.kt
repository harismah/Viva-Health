package com.noop.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VivaRecoveryTest {
    // Thirty nights alternating around 50 ms, so both medians are 50 and ln(HRV) varies by about 0.15.
    private val past = (0 until 30).map { if (it % 2 == 0) 50.0 * kotlin.math.exp(0.15) else 50.0 * kotlin.math.exp(-0.15) }

    @Test
    fun higherHrvThanUsualReadsHigher() {
        val low = VivaRecovery.score(45.0, past, 80.0, 60.0)!!
        val usual = VivaRecovery.score(50.0, past, 80.0, 60.0)!!
        val high = VivaRecovery.score(55.0, past, 80.0, 60.0)!!
        assertTrue(low < usual && usual < high)
        assertTrue(usual in 55.0..85.0)
    }

    @Test
    fun betterSleepAddsAndPoorSleepTakesMore() {
        val base = VivaRecovery.score(50.0, past, 75.0, 60.0)!!
        assertTrue(VivaRecovery.score(50.0, past, 85.0, 60.0)!! > base)
        // Under 65 % sleep the penalty doubles: 10 points below 65 costs more than 10 points above 75 gains.
        val gain = VivaRecovery.score(50.0, past, 85.0, 60.0)!! - base
        val loss = VivaRecovery.score(50.0, past, 55.0, 60.0)!! - VivaRecovery.score(50.0, past, 65.0, 60.0)!!
        assertTrue(-loss > gain)
    }

    @Test
    fun theSaveStepRescoresOnlyDaysWithTenEarlierNights() {
        fun daily(i: Int, hrv: Double) = com.noop.data.DailyMetric(deviceId = "x", day = "1970-01-%02d".format(i), avgHrv = hrv, recovery = 1.0)
        val earlier = (1..9).map { daily(it, past[it]) }
        val window = listOf(daily(10, 50.0), daily(11, 50.0))
        val rows = window.map { com.noop.data.MetricSeriesRow("x", it.day, "sleep_performance", 80.0) }
        val out = IntelligencePersistence.withVivaRecovery(window, rows, earlier)
        assertEquals(1.0, out[0].recovery!!, 0.0)   // nine earlier nights: kept
        assertEquals(VivaRecovery.score(50.0, earlier.map { it.avgHrv!! } + 50.0, 80.0, null)!!, out[1].recovery!!, 1e-12)
    }

    @Test
    fun needsTenEarlierNightsAndCountsMissingConsistencyAs80() {
        assertNull(VivaRecovery.score(50.0, past.take(9), 80.0, 60.0))
        assertEquals(VivaRecovery.score(50.0, past, 80.0, 80.0)!!, VivaRecovery.score(50.0, past, 80.0, null)!!, 1e-12)
        assertEquals(VivaRecovery.score(50.0, past, 80.0, 80.0)!!, VivaRecovery.score(50.0, past, 80.0, 0.0)!!, 1e-12)
    }
}
