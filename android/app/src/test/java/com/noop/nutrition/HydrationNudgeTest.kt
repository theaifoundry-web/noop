package com.noop.nutrition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HydrationNudgeTest {
    private val cfg = HydrationNudge.Config(enabled = true, salt = false)
    private fun eval(st: HydrationNudge.State = HydrationNudge.State(), min: Int, ml: Double, now: Long = 100_000L, worn: Boolean = true, c: HydrationNudge.Config = cfg) =
        HydrationNudge.evaluate(c, st, "2026-11-28", now, min, 7 * 60, 22 * 60, ml, 3000.0, worn, false)

    @Test fun morningGlass() {
        val d = eval(min = 7 * 60 + 30, ml = 0.0)
        assertTrue(d.buzz); assertTrue(d.next.morningDone); assertTrue(d.message.contains("500 ml"))
    }

    @Test fun behindPaceBuzzesOnTrackDoesNot() {
        val st = HydrationNudge.State(day = "2026-11-28", morningDone = true)
        assertTrue(eval(st, min = 14 * 60 + 30, ml = 500.0).buzz)       // expected 1500
        assertFalse(eval(st, min = 14 * 60 + 30, ml = 1400.0).buzz)
    }

    @Test fun gapCapAndBedtime() {
        val st = HydrationNudge.State(day = "2026-11-28", count = 1, lastSec = 100_000L - 30 * 60, morningDone = true)
        assertFalse(eval(st, min = 15 * 60, ml = 0.0).buzz)                // 30 min since last
        val capped = HydrationNudge.State(day = "2026-11-28", count = 6, morningDone = true)
        assertFalse(eval(capped, min = 15 * 60, ml = 0.0).buzz)
        val fresh = HydrationNudge.State(day = "2026-11-28", morningDone = true)
        assertFalse(eval(fresh, min = 21 * 60 + 10, ml = 0.0).buzz)        // last hour before bed
        assertFalse(eval(fresh, min = 15 * 60, ml = 0.0, worn = false).buzz)
    }

    @Test fun newDayResetsAndSaltLine() {
        val old = HydrationNudge.State(day = "2026-11-27", count = 6, morningDone = true)
        val d = eval(old, min = 7 * 60 + 40, ml = 0.0, c = cfg.copy(salt = true))
        assertTrue(d.buzz); assertEquals(1, d.next.count); assertTrue(d.message.contains("salt"))
    }
}
