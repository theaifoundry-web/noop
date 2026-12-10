package com.noop.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Was a mirror of the Swift VitalityEngineTests. Fork (Dec 2026): Android-only change, resting HR and HRV are no
 *  longer Fitness Age factors and the overlap shrink is 0.85, so the expected numbers below are re-pinned. */
class VitalityEngineTest {

    @Test fun averageReadsAtTheirAge() {
        val r = VitalityEngine.compute(VitalityEngine.Inputs(
            chronoAge = 40.0, restingHR = 65.0, vo2max = 45.0, expectedVO2max = 45.0,
            sleepHours = 7.5, sleepConsistency = 0.75, rmssd = 45.0, rmssdNorm = 45.0, steps = 7000.0))!!
        assertEquals(40.0, r.bodyAge, 0.01)
        assertEquals(50.0, r.vitality, 0.01)
        assertEquals(0.0, r.deltaYears, 0.01)
        assertEquals(4, r.factorsUsed) // cardio, sleep, regularity, steps
    }

    @Test fun healthyIsYounger() {
        val r = VitalityEngine.compute(VitalityEngine.Inputs(
            chronoAge = 40.0, restingHR = 52.0, vo2max = 55.5, expectedVO2max = 45.0,
            sleepHours = 7.5, sleepConsistency = 0.9, rmssd = 54.0, rmssdNorm = 45.0, steps = 11000.0))!!
        assertEquals(33.00, r.bodyAge, 0.1)
        assertEquals(67.50, r.vitality, 0.2)
        assertTrue(r.deltaYears > 0)
    }

    @Test fun unhealthyIsOlder() {
        val r = VitalityEngine.compute(VitalityEngine.Inputs(
            chronoAge = 40.0, restingHR = 80.0, vo2max = 34.5, expectedVO2max = 45.0,
            sleepHours = 5.5, sleepConsistency = 0.5, rmssd = 31.5, rmssdNorm = 45.0, steps = 3000.0))!!
        assertEquals(49.06, r.bodyAge, 0.1)
        assertEquals(27.35, r.vitality, 0.2)
        assertTrue(r.deltaYears < 0)
    }

    @Test fun nilBelowMinFactors() {
        assertNull(VitalityEngine.compute(VitalityEngine.Inputs(
            chronoAge = 40.0, restingHR = 65.0, rmssd = 40.0, rmssdNorm = 33.0, sleepHours = 7.5, sleepConsistency = 0.75)))
        assertNotNull(VitalityEngine.compute(VitalityEngine.Inputs(
            chronoAge = 40.0, sleepHours = 7.5, sleepConsistency = 0.75, steps = 7000.0)))
    }

    @Test fun clamps() {
        val young = VitalityEngine.compute(VitalityEngine.Inputs(
            chronoAge = 22.0, restingHR = 40.0, vo2max = 70.0, expectedVO2max = 40.0,
            sleepHours = 7.5, sleepConsistency = 1.0, rmssd = 90.0, rmssdNorm = 45.0, steps = 11000.0))!!
        assertTrue(young.bodyAge >= VitalityEngine.minBodyAge)
        assertTrue(young.vitality in 0.0..100.0)

        val old = VitalityEngine.compute(VitalityEngine.Inputs(
            chronoAge = 85.0, restingHR = 110.0, vo2max = 12.0, expectedVO2max = 35.0,
            sleepHours = 3.0, sleepConsistency = 0.1, rmssd = 8.0, rmssdNorm = 30.0, steps = 200.0))!!
        assertTrue(old.bodyAge <= VitalityEngine.maxBodyAge)
        assertTrue(old.vitality >= 0.0)
    }

    @Test fun rmssdNormByAge() {
        assertEquals(47.0, VitalityEngine.rmssdNorm(20.0), 0.01)
        assertEquals(33.0, VitalityEngine.rmssdNorm(40.0), 0.01)
        assertEquals(31.0, VitalityEngine.rmssdNorm(45.0), 0.01)
        assertEquals(20.0, VitalityEngine.rmssdNorm(90.0), 0.01)
    }

    @Test fun sleepConsistencyTest() {
        assertEquals(1.0, VitalityEngine.sleepConsistency(listOf(7.0, 7.0, 7.0, 7.0))!!, 1e-9)
        assertEquals(0.857, VitalityEngine.sleepConsistency(listOf(6.0, 8.0, 6.0, 8.0))!!, 0.005)
        assertNull(VitalityEngine.sleepConsistency(listOf(7.0, 7.0)))
    }

    @Test fun restingHrAndHrvAreNotCounted() {
        for (rhr in listOf(40.0, 65.0, 110.0)) for (h in listOf(10.0, 45.0, 120.0)) for (asleep in listOf(true, false)) {
            val c = VitalityEngine.contributions(VitalityEngine.Inputs(chronoAge = 40.0, restingHR = rhr,
                rmssd = h, rmssdNorm = 33.0, restingHRIsSleeping = asleep))
            assertTrue(c.isEmpty())
        }
        val base = VitalityEngine.Inputs(chronoAge = 40.0, vo2max = 40.0, expectedVO2max = 45.0, sleepHours = 6.0, steps = 5000.0)
        val withHeart = base.copy(restingHR = 85.0, rmssd = 15.0, rmssdNorm = 33.0)
        assertEquals(VitalityEngine.compute(base)!!.bodyAge, VitalityEngine.compute(withHeart)!!.bodyAge, 1e-12)
    }

    @Test fun bmiAddsHazardOnlyAbove25() {
        fun ln(b: Double) = VitalityEngine.contributions(VitalityEngine.Inputs(chronoAge = 40.0, bmi = b)).first { it.key == "bmi" }.lnHazard
        assertEquals(0.0, ln(22.0), 1e-9)
        assertEquals(0.0, ln(25.0), 1e-9)
        // Fork (Dec 2026): GBMC 2016 category hazards joined at their midpoints.
        assertEquals(0.1823 + (0.3716 - 0.1823) * (30.0 - 28.75) / (32.5 - 28.75), ln(30.0), 1e-9)
        assertEquals(0.8082, ln(45.0), 1e-9) // held at the 40 value
        assertTrue(VitalityEngine.contributions(VitalityEngine.Inputs(chronoAge = 40.0)).none { it.key == "bmi" })
    }

    @Test fun bmiOrNullNeedsBothMeasurements() {
        assertEquals(29.069, VitalityEngine.bmiOrNull(85.0, 171.0)!!, 1e-3)
        assertNull(VitalityEngine.bmiOrNull(0.0, 171.0))
    }
}
