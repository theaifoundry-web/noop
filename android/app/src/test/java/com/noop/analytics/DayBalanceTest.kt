package com.noop.analytics

import com.noop.data.GravitySample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

/**
 * Pins [DayBalanceEngine]: the four parts always add up to the window, still vs moving follows the
 * inactivity reminder's own motion test, holes in the data are "not measured" rather than guessed, and a
 * thinly measured day is withheld.
 */
class DayBalanceTest {

    private val from = 1_700_000_000L

    /** A still wrist: the gravity vector barely changes. */
    private fun still(startS: Long, seconds: Int, everyS: Int = 1) =
        (0 until seconds step everyS).map { g(startS + it, 0.0, 0.0, 1.0) }

    /** Walking: the wrist swings, so the gravity vector moves ~0.4 g between records. */
    private fun walking(startS: Long, seconds: Int) =
        (0 until seconds).map { i ->
            val a = sin(i * 1.7) * 0.4
            g(startS + i, a, 0.0, 1.0 - a * a / 2)
        }

    private fun g(offsetS: Long, x: Double, y: Double, z: Double) =
        GravitySample(deviceId = "d", ts = from + offsetS, x = x, y = y, z = z)

    private fun assertAddsUp(b: DayBalance) =
        assertEquals(b.windowS, b.sleepS + b.stillS + b.movingS + b.unmeasuredS)

    @Test
    fun deskMorningThenAWalk() {
        // 2 h still, 30 min walking, 1 h still.
        val grav = still(0, 7200) + walking(7200, 1800) + still(9000, 3600)
        val b = DayBalanceEngine.compute(grav, emptyList(), from, from + 12_600)
        assertAddsUp(b)
        assertEquals(0L, b.sleepS)
        // The 4-minute smoothing blurs each edge by up to a few minutes; the totals stay close.
        assertTrue("moving ${b.movingS}", b.movingS in 1500L..2100L)
        assertTrue("still ${b.stillS}", b.stillS in 10_500L..11_100L)
        assertEquals(0L, b.unmeasuredS)
        assertEquals(2, b.longStillStretches)
        assertTrue("longest ${b.longestStillS}", b.longestStillS in 6900L..7400L)
        assertTrue(b.enoughData)
    }

    @Test
    fun sleepIsLeftOutOfStillAndMoving() {
        // Asleep 0..6 h (wrist still), then 2 h still awake.
        val grav = still(0, 8 * 3600, everyS = 2)
        val b = DayBalanceEngine.compute(grav, listOf(SleepSpan(from - 3600, from + 6 * 3600)), from, from + 8 * 3600)
        assertAddsUp(b)
        assertEquals(6 * 3600L, b.sleepS)
        assertEquals(2 * 3600L, b.stillS)
        assertEquals(0L, b.movingS)
        assertEquals(2 * 3600L, b.longestStillS)
    }

    @Test
    fun holesAreNotMeasuredAndEndAStretch() {
        // 40 min still, a 1 h hole (band off), 40 min still.
        val grav = still(0, 2400) + still(6000, 2400)
        val b = DayBalanceEngine.compute(grav, emptyList(), from, from + 8400)
        assertAddsUp(b)
        // Records 1 s apart cover 1 s each; the last before the hole covers only MAX_CREDIT_GAP_S of it,
        // and the day's final record covers the one second left in the window.
        assertEquals(2399L + DayBalanceEngine.MAX_CREDIT_GAP_S + 2400L, b.stillS)
        assertEquals(8400L - b.stillS, b.unmeasuredS)
        assertEquals(2, b.longStillStretches)
        assertTrue(b.longestStillS < 3600L)
    }

    @Test
    fun aBriefReachDoesNotBreakAStillStretch() {
        // 20 s of arm movement in the middle of 2 h at a desk stays under the smoothed threshold.
        val grav = still(0, 3600) + walking(3600, 20) + still(3620, 3600)
        val b = DayBalanceEngine.compute(grav, emptyList(), from, from + 7220)
        assertAddsUp(b)
        assertEquals(1, b.longStillStretches)
        assertTrue(b.longestStillS >= 7000L)
    }

    @Test
    fun thinlyMeasuredDayIsWithheld() {
        // 10 h awake, only 2 h of motion data.
        val grav = still(0, 7200)
        val b = DayBalanceEngine.compute(grav, emptyList(), from, from + 36_000)
        assertAddsUp(b)
        assertTrue(b.coverage < DayBalanceEngine.MIN_COVERAGE)
        assertFalse(b.enoughData)
    }

    @Test
    fun noDataAtAll() {
        val b = DayBalanceEngine.compute(emptyList(), listOf(SleepSpan(from, from + 3600)), from, from + 7200)
        assertAddsUp(b)
        assertEquals(3600L, b.sleepS)
        assertEquals(3600L, b.unmeasuredS)
        assertFalse(b.enoughData)
    }

    @Test
    fun overlappingSleepSpansCountOnce() {
        val sleep = listOf(SleepSpan(from, from + 3600), SleepSpan(from + 1800, from + 5400))
        val b = DayBalanceEngine.compute(still(0, 7200), sleep, from, from + 7200)
        assertAddsUp(b)
        assertEquals(5400L, b.sleepS)
        assertEquals(1800L, b.stillS)
    }
}
