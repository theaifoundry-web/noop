package com.noop.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FitnessAgeDietBmiTest {
    @Test fun bmiFollowsThePublishedBands() {
        assertEquals(0.0, VitalityEngine.bmiLnHazard(23.0), 1e-9)
        assertEquals(0.0677, VitalityEngine.bmiLnHazard(26.25), 1e-9)
        assertEquals(0.1823, VitalityEngine.bmiLnHazard(28.75), 1e-9)
        assertEquals(0.8082, VitalityEngine.bmiLnHazard(45.0), 1e-9)
    }

    @Test fun bmiCountsAtHalfWeightWithCardioFitness() {
        val base = VitalityEngine.Inputs(chronoAge = 26.0, bmi = 27.3)
        val alone = VitalityEngine.contributions(base).first { it.key == "bmi" }.lnHazard
        val withFit = VitalityEngine.contributions(base.copy(vo2max = 45.0, expectedVO2max = 47.0)).first { it.key == "bmi" }.lnHazard
        assertEquals(alone * VitalityEngine.BMI_WITH_FITNESS_WEIGHT, withFit, 1e-12)
    }

    @Test fun dietIsNeutralAt50AndBoundedAtTheEnds() {
        assertEquals(0.0, VitalityEngine.dietLnHazard(50.0), 1e-12)
        assertTrue(VitalityEngine.dietLnHazard(90.0) < 0)
        assertEquals(VitalityEngine.dietLnHazard(80.0), VitalityEngine.dietLnHazard(100.0), 1e-12)
        assertEquals(-VitalityEngine.dietLnHazard(20.0), VitalityEngine.dietLnHazard(80.0), 1e-12)
    }

    @Test fun oneShiftedNightNoLongerZeroesRegularity() {
        // 27 nights at 23:30 ±10 min and one at 03:30.
        val beds = (0 until 27).map { 23 * 60 + 20 + (it % 3) * 10 } + listOf(3 * 60 + 30)
        val wakes = (0 until 27).map { 7 * 60 + (it % 3) * 10 } + listOf(11 * 60)
        val c = SleepTiming.timingConsistency(beds, wakes)!!
        assertTrue("got $c", c > 0.9)
    }
}
