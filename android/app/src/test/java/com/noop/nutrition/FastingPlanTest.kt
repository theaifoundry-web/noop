package com.noop.nutrition

import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FastingPlanTest {
    private val zone = ZoneOffset.UTC
    private val d1 = LocalDate.of(2026, 12, 1)
    private fun at(day: LocalDate, h: Int, m: Int = 0) = day.atStartOfDay(zone).toEpochSecond() + h * 3600L + m * 60L

    @Test fun twelveHourPlanFillsTwelveHourWindow() {
        val s = FastingPlan.defaultSlots(8 * 60, 12)
        assertEquals(4, s.size)
        assertEquals(8 * 60, s.first().startMin)
        assertEquals(20 * 60, s.last().endMin)
        assertTrue(s[2].snack)
        assertTrue(FastingPlan.longestGapMinutes(s) <= 4 * 60)
        assertEquals(s, FastingPlan.sanitize(s))
    }

    @Test fun sixteenHourPlanFitsEightHours() {
        val s = FastingPlan.defaultSlots(10 * 60, 16)
        assertEquals(18 * 60, s.last().endMin)
        assertEquals(s, FastingPlan.sanitize(s)) // no overlaps
    }

    @Test fun targetHistoryAppliesFromItsDay() {
        var h = FastingPlan.withChange(emptyList(), "2026-12-01", 12)
        h = FastingPlan.withChange(h, "2026-12-10", 16)
        assertEquals(12, FastingPlan.targetFor("2026-12-05", h))
        assertEquals(16, FastingPlan.targetFor("2026-12-10", h))
        assertEquals(16, FastingPlan.targetFor("2026-12-31", h))
        assertEquals(12, FastingPlan.targetFor("2026-11-01", h)) // before any change: earliest
        // Changing twice on one day keeps only the last.
        h = FastingPlan.withChange(h, "2026-12-10", 14)
        assertEquals(2, h.size)
        assertEquals(14, FastingPlan.targetFor("2026-12-11", h))
    }

    @Test fun dailyFastIsGapToFirstMeal() {
        val meals = listOf(at(d1, 8), at(d1, 13), at(d1, 19, 30), at(d1.plusDays(1), 9))
        val f = FastingPlan.dailyFasts(meals, zone, listOf(FastingPlan.TargetChange("2026-12-01", 13)), d1, d1.plusDays(1))
        assertEquals(1, f.size) // day 1 has no meal before it
        assertEquals(13.5, f[0].hours, 1e-9)
        assertTrue(f[0].met)
    }

    @Test fun slotsMatchMealsOnce() {
        val slots = FastingPlan.defaultSlots(8 * 60, 12)
        val meals = listOf(at(d1, 8, 20), at(d1, 8, 40))
        val st = FastingPlan.slotStatuses(slots, d1, zone, meals, at(d1, 15))
        assertEquals(FastingPlan.SlotState.EATEN, st[0].state)
        assertEquals(FastingPlan.SlotState.MISSED, st[1].state) // second bite doesn't count as lunch
        assertEquals(FastingPlan.SlotState.UPCOMING, st[3].state)
    }

    @Test fun lateFirstMealIsBreakfastNotLunch() {
        // 12 h plan from 08:00: breakfast 08:00, lunch ~12:18, snack ~16:09, dinner 19:00.
        val slots = FastingPlan.defaultSlots(8 * 60, 12)
        val eaten = listOf(FastingPlan.Eaten(at(d1, 12, 9)), FastingPlan.Eaten(at(d1, 12, 25)), FastingPlan.Eaten(at(d1, 18, 22)))
        val m = FastingPlan.matchDay(slots, d1, zone, eaten, at(d1, 21))
        assertEquals(at(d1, 12, 9), m.statuses[0].eatenAt) // breakfast, even at noon
        assertTrue(m.statuses[0].offWindow)
        assertEquals(FastingPlan.SlotState.MISSED, m.statuses[1].state) // 12:25 is the same sitting
        assertEquals(at(d1, 18, 22), m.statuses[3].eatenAt) // nearer dinner than lunch
        assertTrue(m.statuses[3].offWindow)
        assertTrue(m.extras.isEmpty())
    }

    @Test fun snacksFillTheSnackSlotAndExtrasAreKept() {
        val slots = FastingPlan.defaultSlots(8 * 60, 12)
        val eaten = listOf(
            FastingPlan.Eaten(at(d1, 8, 10)),
            FastingPlan.Eaten(at(d1, 10, 0), snack = true),
            FastingPlan.Eaten(at(d1, 12, 40)),
            FastingPlan.Eaten(at(d1, 19, 15)),
            FastingPlan.Eaten(at(d1, 21, 0)),
        )
        val m = FastingPlan.matchDay(slots, d1, zone, eaten, at(d1, 22))
        assertEquals(listOf(at(d1, 8, 10), at(d1, 12, 40), at(d1, 10, 0), at(d1, 19, 15)), m.statuses.map { it.eatenAt })
        assertEquals(listOf(false, false, true, false), m.statuses.map { it.offWindow })
        assertEquals(listOf(at(d1, 21, 0)), m.extras)
    }

    @Test fun occasionsGroupBitesWithinHalfAnHour() {
        val o = FastingPlan.occasions(listOf(
            FastingPlan.Eaten(at(d1, 9, 0), snack = true),
            FastingPlan.Eaten(at(d1, 9, 20)),
            FastingPlan.Eaten(at(d1, 15, 0), snack = true),
            FastingPlan.Eaten(at(d1, 15, 31), snack = true),
        ))
        assertEquals(listOf(at(d1, 9), at(d1, 15), at(d1, 15, 31)), o.map { it.ts })
        assertEquals(listOf(false, true, true), o.map { it.snack })
    }

    @Test fun statusPhases() {
        val slots = FastingPlan.defaultSlots(8 * 60, 12)
        val last = at(d1, 20)
        val night = FastingPlan.status(at(d1, 23), last, 12, slots, d1, zone)
        assertEquals(FastingPlan.Phase.FASTING, night.phase)
        assertEquals(at(d1.plusDays(1), 8), night.targetReachedAt)
        val noon = FastingPlan.status(at(d1, 12), at(d1, 8), 12, slots, d1, zone)
        assertEquals(FastingPlan.Phase.EATING_WINDOW, noon.phase)
        assertEquals(FastingPlan.Phase.NO_DATA, FastingPlan.status(at(d1, 12), null, 12, slots, d1, zone).phase)
    }
}
