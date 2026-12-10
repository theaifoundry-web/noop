package com.noop.analytics

import com.noop.data.DailyMetric
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FitnessAgeWeekTest {
    private fun d(s: String) = LocalDate.parse(s)

    @Test fun weekEndIsYesterdaySoTheWindowRollsDaily() {
        assertEquals(d("2026-11-27"), FitnessAgeWeek.weekEnd(d("2026-11-28"))) // today is not complete yet
        assertEquals(d("2026-11-28"), FitnessAgeWeek.weekEnd(d("2026-11-29")))
        assertEquals(d("2026-12-03"), FitnessAgeWeek.weekEnd(d("2026-12-04"))) // moves every day
        assertEquals(d("2026-11-22"), FitnessAgeWeek.weekStart(d("2026-11-28")))
    }

    @Test fun usesOnlyThatWeeksDays_andWeeklyFigures() {
        val days = (15..30).map { i ->
            val day = LocalDate.of(2026, 11, i).toString()
            DailyMetric(deviceId = "x", day = day, restingHr = 50 + i, totalSleepMin = 420.0, steps = 1000 * (i - 14), avgHrv = 40.0)
        }
        val week = FitnessAgeWeek.daysIn(days, d("2026-11-28"))
        assertEquals((22..28).map { LocalDate.of(2026, 11, it).toString() }, week.map { it.day })
        val inp = FitnessAgeWeek.inputs(week, 26.0, "male", null, null, 0.4, null)
        assertEquals(75.0, inp.restingHR!!, 1e-9) // median of 72..78
        assertEquals(11000.0, inp.steps!!, 1e-9) // mean of 8000..14000
        assertEquals(7.0, inp.sleepHours!!, 1e-9)
        assertEquals(0.4, inp.sleepRegularity!!, 1e-9)
        assertNull(inp.sleepConsistency)
    }

    @Test fun regularityIsTheSleepScoresValueAtTheWeeksEnd() {
        val byDay = mapOf("2026-11-20" to 0.9, "2026-11-25" to 0.6, "2026-11-27" to 0.1, "2026-11-30" to 1.0)
        assertEquals(0.1, FitnessAgeWeek.regularityAt(byDay, d("2026-11-28"))!!, 1e-9)
        assertNull(FitnessAgeWeek.regularityAt(byDay, d("2026-11-14")))
    }

    @Test fun irregularTimesAddYears_andRegularTimesTakeThemOff() {
        fun years(r: Double) = VitalityEngine.contributions(VitalityEngine.Inputs(chronoAge = 30.0, sleepRegularity = r))
            .single { it.key == "consistency" }.lnHazard * VitalityEngine.overlapShrink / (kotlin.math.ln(2.0) / 8.0)
        assertTrue(years(0.0) > 1.2) // 0 of 15 on the sleep score now adds years, never takes them off
        assertTrue(years(1.0) < -1.2)
        assertEquals(0.0, years(0.5), 1e-9)
        // The timing measure wins over the old duration one when both are given.
        val both = VitalityEngine.contributions(VitalityEngine.Inputs(chronoAge = 30.0, sleepConsistency = 1.0, sleepRegularity = 0.0))
        assertTrue(both.single { it.key == "consistency" }.lnHazard > 0)
    }

    private fun row(day: String, rhr: Int? = 55, hrv: Double? = 60.0, sleepMin: Double? = 450.0, steps: Int? = 8000) =
        DailyMetric(deviceId = "x", day = day, restingHr = rhr, avgHrv = hrv, totalSleepMin = sleepMin, steps = steps)

    private fun build(week: List<DailyMetric>, recent: List<DailyMetric>, reg: Map<String, Double> = emptyMap()) =
        FitnessAgeWeek.build(week, recent, d("2026-11-28"), d("2026-11-30"), 26.0, "male", 24.0,
            vo2For = { days -> if (days.any { it.restingHr != null }) 45.0 else null }, regularityByDay = reg, extras = null,
            dietIndex = 50.0)

    @Test fun aThinWeekUsesTheLastSevenDays_andNamesThem() {
        // The week has one steps day only; the last 7 days have four.
        val week = listOf(row("2026-11-23", steps = null), row("2026-11-24", steps = null), row("2026-11-25", steps = 5000))
        val recent = (24..30).map { row("2026-11-$it", steps = if (it >= 27) 9000 else null) }
        val b = build(week, recent, mapOf("2026-11-26" to 0.5))
        assertEquals(9000.0, b.inputs.steps!!, 1e-9)
        assertEquals(listOf("Daily steps"), b.fromLastSevenDays)
        assertTrue(b.missing.isEmpty())
    }

    @Test fun restingHrAndHrvAreNotFitnessAgeFactors() {
        // Fork (Dec 2026): neither is passed in nor named as missing, even when the week has none of either.
        val week = (22..28).map { row("2026-11-$it", hrv = null) }
        val b = build(week, week, mapOf("2026-11-27" to 0.5))
        assertNull(b.inputs.restingHR)
        assertNull(b.inputs.rmssd)
        assertTrue(b.missing.isEmpty())
        val r = VitalityEngine.compute(b.inputs)!!
        assertTrue(r.contributions.none { it.key == "rhr" || it.key == "hrv" })
        assertEquals(45.0, b.inputs.vo2max!!, 1e-9) // resting HR still feeds the cardio estimate
    }

    @Test fun anEmptyWeekFallsBackFactorByFactor_andMissingFactorsAreNamed() {
        val recent = (24..30).map { row("2026-11-$it", steps = null) }
        val b = build(emptyList(), recent, mapOf("2026-11-29" to 0.7))
        assertEquals(7.5, b.inputs.sleepHours!!, 1e-9)
        assertEquals(45.0, b.inputs.vo2max!!, 1e-9)
        assertEquals(0.7, b.inputs.sleepRegularity!!, 1e-9)
        assertNull(b.inputs.steps)
        assertEquals(listOf("Daily steps"), b.missing)
        assertEquals(
            listOf("Cardio fitness", "Sleep duration", "Sleep regularity"),
            b.fromLastSevenDays,
        )
        // Enough factors for a Fitness Age, unlike the week alone.
        assertTrue(VitalityEngine.compute(b.inputs) != null)
    }

    @Test fun aFullWeekIsUsedAsIs() {
        val week = (22..28).map { row("2026-11-$it") }
        val b = build(week, (24..30).map { row("2026-11-$it", steps = 1000) }, mapOf("2026-11-27" to 0.3))
        assertEquals(8000.0, b.inputs.steps!!, 1e-9)
        assertTrue(b.fromLastSevenDays.isEmpty())
        assertTrue(b.missing.isEmpty())
    }

    @Test fun noNutritionIndexNamesDietAsNotCounted() {
        val week = (22..28).map { row("2026-11-$it") }
        val b = FitnessAgeWeek.build(week, week, d("2026-11-28"), d("2026-11-30"), 26.0, "male", 24.0,
            vo2For = { 45.0 }, regularityByDay = mapOf("2026-11-27" to 0.3), extras = null)
        assertEquals(listOf(FitnessAgeWeek.DIET_MISSING_LABEL), b.missing)
        assertNull(b.inputs.dietIndex)
    }

    @Test fun lastSevenDaysEndsToday() {
        val days = (20..30).map { row("2026-11-$it") }
        assertEquals((24..30).map { "2026-11-$it" }, FitnessAgeWeek.lastSevenDays(days, d("2026-11-30")).map { it.day })
    }
}
