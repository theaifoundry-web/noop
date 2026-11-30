package com.noop.nutrition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NutritionPaceTest {
    private val w = NutritionPace.Window(7 * 60, 22 * 60)

    @Test fun beforeWindowEverythingIsGreen() {
        val f = NutritionPace.elapsedFraction(6 * 60, w)
        assertEquals(0.0, f, 1e-9)
        val r = NutritionPace.evaluate(NutrientMetric.WATER, 0.0, 3000.0, f)
        assertEquals(NutritionPace.Status.ON_TRACK, r.status)
    }

    @Test fun waterBehindPaceTurnsRed() {
        // 14:30 is half way through 07:00-22:00, so 1500 ml expected.
        val f = NutritionPace.elapsedFraction(14 * 60 + 30, w)
        assertEquals(0.5, f, 1e-9)
        assertEquals(NutritionPace.Status.ON_TRACK, NutritionPace.evaluate(NutrientMetric.WATER, 1300.0, 3000.0, f).status)
        assertEquals(NutritionPace.Status.SLIGHTLY_BEHIND, NutritionPace.evaluate(NutrientMetric.WATER, 1100.0, 3000.0, f).status)
        assertEquals(NutritionPace.Status.BEHIND, NutritionPace.evaluate(NutrientMetric.WATER, 500.0, 3000.0, f).status)
    }

    @Test fun caloriesOverTargetIsAmberProteinOverIsMet() {
        assertEquals(NutritionPace.Status.OVER, NutritionPace.evaluate(NutrientMetric.CALORIES, 2500.0, 2200.0, 1.0).status)
        assertEquals(NutritionPace.Status.MET, NutritionPace.evaluate(NutrientMetric.PROTEIN, 200.0, 120.0, 1.0).status)
    }

    @Test fun noTargetIsNeutral() {
        assertEquals(NutritionPace.Status.NO_TARGET, NutritionPace.evaluate(NutrientMetric.FAT, 50.0, 0.0, 0.5).status)
    }

    @Test fun pastAndFutureDays() {
        assertEquals(1.0, NutritionPace.elapsedFraction(8 * 60, w, -1), 1e-9)
        assertEquals(0.0, NutritionPace.elapsedFraction(20 * 60, w, 1), 1e-9)
    }

    @Test fun brokenWindowIsRepaired() {
        val bad = NutritionPace.Window(22 * 60, 7 * 60)
        val f = NutritionPace.elapsedFraction(14 * 60 + 30, bad)
        assertEquals(0.5, f, 1e-9)
    }

    @Test fun dayMetUsesGrace() {
        assertTrue(NutritionPace.dayMet(NutrientMetric.WATER, 2900.0, 3000.0) == true)
        assertTrue(NutritionPace.dayMet(NutrientMetric.WATER, 1500.0, 3000.0) == false)
        assertTrue(NutritionPace.dayMet(NutrientMetric.WATER, 1500.0, 0.0) == null)
    }
}
