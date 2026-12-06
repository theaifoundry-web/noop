package com.noop.nutrition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NutritionIndexTest {
    private fun day(i: Int, kcal: Double, fibre: Double = 25.0, whole: Double = 3.0, proc: Double = 1.0, n: Int = 4) =
        NutritionIndex.Day("2026-12-0$i", kcal, 110.0, 70.0, fibre, 2500.0, if (kcal > 0) n else 0, whole, proc)

    @Test fun needsThreeLoggedDays() {
        val days = (1..7).map { day(it, if (it <= 2) 2000.0 else 0.0) }
        val r = NutritionIndex.compute(days, 2200.0, 3000.0, 80.0)
        assertNull(r.index)
        assertEquals(1, r.daysNeeded)
    }

    @Test fun aBalancedWeekScoresWell() {
        val r = NutritionIndex.compute((1..7).map { day(it, 2150.0, fibre = 32.0, whole = 5.0, proc = 0.0) }, 2200.0, 2500.0, 80.0)
        assertTrue("got ${r.index}", r.index!! >= 90)
    }

    @Test fun aProcessedLowFibreWeekScoresPoorly() {
        val r = NutritionIndex.compute((1..7).map { day(it, 3200.0, fibre = 8.0, whole = 0.0, proc = 4.0) }, 2200.0, 3000.0, 80.0)
        assertTrue("got ${r.index}", r.index!! < 45)
    }

    @Test fun pointsAddUpToTheIndex() {
        val r = NutritionIndex.compute((1..7).map { day(it, 1900.0) }, 2200.0, 3000.0, 80.0)
        assertEquals(r.index!!, r.parts.sumOf { it.points }, 1e-9)
        assertEquals(100.0, r.parts.sumOf { it.maxPoints }, 1e-9)
    }

    @Test fun partlyLoggedDaysDoNotCountForCalories() {
        // Three full days on target plus four breakfast-only days: calories stay on target.
        val days = (1..7).map { day(it, if (it <= 3) 2200.0 else 400.0) }
        val r = NutritionIndex.compute(days, 2200.0, 3000.0, 80.0)
        val cal = r.parts.first { it.part == NutritionIndex.Part.CALORIES }
        assertEquals(100.0, cal.score!!, 1e-9)
        assertEquals(3, r.fullDays)
    }

    @Test fun classifiesCommonFoods() {
        assertEquals(1.0 to 0.0, NutritionIndex.classify("Lentil dal"))
        assertEquals(0.0 to 1.0, NutritionIndex.classify("Cheeseburger and fries"))
        assertEquals(0.5 to 0.5, NutritionIndex.classify("Fried fish"))
        assertEquals(0.0 to 0.0, NutritionIndex.classify("Black coffee"))
        assertEquals(0.0 to 0.0, NutritionIndex.classify("Champagne")) // no "ham" inside a word
    }
}
