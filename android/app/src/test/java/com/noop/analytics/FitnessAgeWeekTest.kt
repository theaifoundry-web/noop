package com.noop.analytics

import com.noop.data.DailyMetric
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FitnessAgeWeekTest {
    private fun d(s: String) = LocalDate.parse(s)

    @Test fun weekEndIsTheLastCompleteSaturday() {
        // 2026-11-28 is a Saturday.
        assertEquals(d("2026-11-21"), FitnessAgeWeek.weekEnd(d("2026-11-28"))) // Saturday itself is not complete yet
        assertEquals(d("2026-11-28"), FitnessAgeWeek.weekEnd(d("2026-11-29"))) // Sunday: the week just ended
        assertEquals(d("2026-11-28"), FitnessAgeWeek.weekEnd(d("2026-12-04"))) // stays put all week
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
            .single { it.key == "consistency" }.lnHazard * 0.75 / (kotlin.math.ln(2.0) / 8.0)
        assertTrue(years(0.0) > 1.2) // 0 of 15 on the sleep score now adds years, never takes them off
        assertTrue(years(1.0) < -1.2)
        assertEquals(0.0, years(0.5), 1e-9)
        // The timing measure wins over the old duration one when both are given.
        val both = VitalityEngine.contributions(VitalityEngine.Inputs(chronoAge = 30.0, sleepConsistency = 1.0, sleepRegularity = 0.0))
        assertTrue(both.single { it.key == "consistency" }.lnHazard > 0)
    }
}
