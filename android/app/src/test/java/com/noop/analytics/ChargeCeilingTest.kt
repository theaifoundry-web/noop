package com.noop.analytics

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

/** Fork: a young baseline with a tiny spread must not pin Charge at 100 (or 0). */
class ChargeCeilingTest {
    private val young = BaselineState(baseline = 60.0, spread = 2.0, nValid = 4, nightsSinceUpdate = 0, status = BaselineStatus.PROVISIONAL)
    private val rhrB = BaselineState(baseline = 55.0, spread = 1.0, nValid = 4, nightsSinceUpdate = 0, status = BaselineStatus.PROVISIONAL)

    @Test fun aGreatNightTopsOutBelow100() {
        val s = RecoveryScorer.recovery(hrv = 105.0, rhr = 45.0, resp = null, hrvBaseline = young, rhrBaseline = rhrB,
            respBaseline = null, sleepPerf = 1.0)!!
        assertTrue("got $s", s.roundToInt() <= 99)
        assertTrue("got $s", s > 90)
    }

    @Test fun aTerribleNightStaysAbove0() {
        val s = RecoveryScorer.recovery(hrv = 20.0, rhr = 70.0, resp = null, hrvBaseline = young, rhrBaseline = rhrB,
            respBaseline = null, sleepPerf = 0.3)!!
        assertTrue("got $s", s.roundToInt() >= 1)
    }
}
