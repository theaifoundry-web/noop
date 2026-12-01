package com.noop.cerebral

import com.noop.data.GravitySample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeskResetEngineTest {

    private val step = 30L
    private val t0 = 1_800_000_000L

    /** Build gravity from (minutes, moving) pieces starting at [start], one sample every 30 s. */
    private fun grav(start: Long, vararg pieces: Pair<Int, Boolean>): List<GravitySample> {
        val out = ArrayList<GravitySample>()
        var t = start
        var flip = false
        for ((min, moving) in pieces) {
            repeat((min * 60 / step).toInt()) {
                flip = !flip
                val x = if (moving) (if (flip) 0.3 else 0.0) else (if (flip) 0.01 else 0.0)
                out += GravitySample(deviceId = "d", ts = t, x = x, y = 0.0, z = 1.0)
                t += step
            }
        }
        return out
    }

    private val wake = t0 - 3 * 3600L
    private val bed = t0 + 12 * 3600L

    @Test fun buzzesOnceAfterALongSitWhileStillSitting() {
        val g = grav(t0, 50 to false)
        val now = g.last().ts + 60
        val d = DeskResetEngine.evaluate(g, now, wake, bed, worn = true, state = DeskResetEngine.State())
        assertTrue(d.buzz)
        // The next sync, same sit still going: no second buzz.
        val g2 = grav(t0, 65 to false)
        val d2 = DeskResetEngine.evaluate(g2, g2.last().ts + 60, wake, bed, true, d.next)
        assertFalse(d2.buzz)
    }

    @Test fun noBuzzBeforeTheThreshold() {
        val g = grav(t0, 40 to false)
        assertFalse(DeskResetEngine.evaluate(g, g.last().ts + 60, wake, bed, true, DeskResetEngine.State()).buzz)
    }

    @Test fun noBuzzWhenAlreadyUpAndWalking() {
        val g = grav(t0, 50 to false, 5 to true)
        val d = DeskResetEngine.evaluate(g, g.last().ts + 60, wake, bed, true, DeskResetEngine.State())
        assertFalse(d.buzz)
        // ...and that walk is counted as a desk reset.
        assertEquals(1, d.resets.size)
    }

    @Test fun noBuzzInTheFirstHourAfterWaking() {
        val g = grav(t0, 50 to false)
        val justWoke = t0 - 10 * 60L
        assertFalse(DeskResetEngine.evaluate(g, g.last().ts + 60, justWoke, bed, true, DeskResetEngine.State()).buzz)
    }

    @Test fun noBuzzInTheHourBeforeBed() {
        val g = grav(t0, 50 to false)
        val soonBed = g.last().ts + 30 * 60L
        assertFalse(DeskResetEngine.evaluate(g, g.last().ts + 60, wake, soonBed, true, DeskResetEngine.State()).buzz)
    }

    @Test fun noBuzzOffTheWristOrFromStaleData() {
        val g = grav(t0, 50 to false)
        assertFalse(DeskResetEngine.evaluate(g, g.last().ts + 60, wake, bed, false, DeskResetEngine.State()).buzz)
        assertFalse(DeskResetEngine.evaluate(g, g.last().ts + 3600, wake, bed, true, DeskResetEngine.State()).buzz)
    }

    @Test fun eachWalkIsCountedOnceAndShortOrUnearnedWalksAreNot() {
        // 35 min sit + 3 min walk (counts), 10 min sit + 3 min walk (sit too short), 40 min sit + 1 min walk (walk too short).
        val g = grav(t0, 35 to false, 3 to true, 10 to false, 3 to true, 40 to false, 1 to true, 5 to false)
        val d = DeskResetEngine.evaluate(g, g.last().ts + 60, wake, bed, true, DeskResetEngine.State())
        assertEquals(1, d.resets.size)
        val again = DeskResetEngine.evaluate(g, g.last().ts + 60, wake, bed, true, d.next)
        assertEquals(0, again.resets.size)
    }

    @Test fun usualBedtimeHandlesMidnight() {
        assertEquals(23 * 60 + 45, DeskResetEngine.usualBedtimeMinute(listOf(23 * 60 + 30, 23 * 60 + 45, 0 * 60 + 15)))
        assertEquals(30, DeskResetEngine.usualBedtimeMinute(listOf(0 * 60 + 15, 0 * 60 + 30, 0 * 60 + 45)))
    }
}
