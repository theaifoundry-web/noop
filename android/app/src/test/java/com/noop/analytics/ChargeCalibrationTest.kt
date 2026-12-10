package com.noop.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fork (Dec 2026): pins the recalibrated Charge curve against whole nights rather than single constants.
 * The reported night: HRV 78 against a 98 ms baseline, resting HR 57 against 49, Rest 57%, skin -0.3 °C, on a
 * young baseline whose spread sits at its floor. It read 3 before; it should read as a red day, not near zero.
 */
class ChargeCalibrationTest {
    private fun b(mean: Double, spread: Double) = RecoveryScorer.DriverBaseline(mean, spread)
    private val floorHrv = b(98.0, 5.0)   // HRV config floorSpread
    private val floorRhr = b(49.0, 2.0)   // resting-HR config floorSpread

    private fun charge(hrv: Double, rhr: Double, sleep: Double, skin: Double? = null) = RecoveryScorer.recovery(
        hrv = hrv, rhr = rhr, resp = null, hrvBaseline = floorHrv, rhrBaseline = floorRhr, respBaseline = null,
        sleepPerf = sleep, skinTempDev = skin,
    )!!

    @Test fun aNightAtBaselineReadsThePopulationAverage() {
        assertEquals(58.0, charge(98.0, 49.0, RecoveryScorer.sleepPerfCenter, 0.0), 0.5)
    }

    @Test fun theReportedRoughNightIsRedButNotNearZero() {
        val s = charge(78.0, 57.0, 0.57, -0.3)
        assertTrue("got $s", s in 18.0..34.0)
    }

    @Test fun aSickDayPatternReadsLowerThanARoughNight() {
        val rough = charge(78.0, 57.0, 0.57, -0.3)
        val sick = charge(49.0, 64.0, 0.40, 1.0)
        assertTrue("sick $sick rough $rough", sick < rough && sick < 18.0)
    }

    @Test fun aStrongNightReadsGreen() {
        val s = charge(122.0, 45.0, 0.95, 0.0)
        assertTrue("got $s", s >= RecoveryScorer.bandYellowMax)
    }

    @Test fun aWidePersonalSpreadIsUsedAsIs() {
        // Personal HRV sigma 1.253 * 20 / 98 ≈ 0.26 ln, wider than the 0.15 floor, so the dip counts for less.
        val wide = RecoveryScorer.hrvTermZ(78.0, 98.0, 20.0)
        val floor = RecoveryScorer.hrvTermZ(78.0, 98.0, 5.0)
        assertTrue("wide $wide floor $floor", wide > floor && floor < 0)
    }

    @Test fun theSoftLimitIsMonotonicAndBounded() {
        var last = -10.0
        for (i in -100..100) {
            val v = RecoveryScorer.softCap(i / 10.0)
            assertTrue(v >= last); assertTrue(kotlin.math.abs(v) < RecoveryScorer.termZCap); last = v
        }
    }
}
