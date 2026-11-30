package com.noop.cerebral

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CerebralScoreTest {

    private fun h(id: String, weight: Int, credit: Double) =
        CerebralScore.HabitState(CerebralHabit(id, id, HabitGroup.DAYTIME, weight), credit)

    @Test fun todayIsAboutAQuarterOfTheRollingScore() {
        val share = CerebralScore.todayShare()
        assertTrue("today share $share", share in 0.24..0.27)
    }

    @Test fun rollingSkipsDaysBeforeTheStartAndRenormalises() {
        assertNull(CerebralScore.rolling(listOf(null, null)))
        assertEquals(80.0, CerebralScore.rolling(listOf(80.0, null, null))!!, 1e-9)
        // Equal days give that value whatever the weights.
        assertEquals(50.0, CerebralScore.rolling(List(7) { 50.0 })!!, 1e-9)
        // A better today pulls the score up more than a better day a week ago.
        val recent = CerebralScore.rolling(listOf(100.0) + List(6) { 50.0 })!!
        val old = CerebralScore.rolling(List(6) { 50.0 } + listOf(100.0))!!
        assertTrue(recent > old)
    }

    @Test fun workoutImpactFollowsZonesAndLength() {
        fun w(dur: Double, zones: List<Double>?, strength: Boolean = false) =
            CerebralScore.workoutImpact(CerebralScore.WorkoutInput("w", dur, zones, strength)).points
        assertEquals(0.0, w(8.0, listOf(0.0, 8.0, 0.0, 0.0, 0.0)), 1e-9) // too short
        assertEquals(9.0, w(30.0, listOf(0.0, 30.0, 0.0, 0.0, 0.0)), 1e-9) // 30 min Z2
        assertEquals(10.0, w(60.0, listOf(0.0, 60.0, 0.0, 0.0, 0.0)), 1e-9) // capped
        assertEquals(4.0, w(40.0, null, strength = true), 1e-9) // strength, no zone data
        assertEquals(-4.0, w(25.0, listOf(0.0, 0.0, 0.0, 10.0, 10.0)), 1e-9) // 20 min hard: -0.4 * 10
        assertEquals(-10.0, w(90.0, listOf(0.0, 0.0, 0.0, 45.0, 45.0)), 1e-9) // penalty capped
    }

    @Test fun dayScoreRenormalisesWithoutMarkers() {
        val r = CerebralScore.day(CerebralScore.DayInput("2026-11-30", listOf(h("a", 1, 1.0)), emptyList(), emptyList(), CerebralScore.Markers()))
        assertEquals(100.0, r.score, 1e-9)
        assertNull(r.markers)
        val withMarkers = CerebralScore.day(CerebralScore.DayInput("2026-11-30", listOf(h("a", 1, 1.0)), emptyList(), emptyList(),
            CerebralScore.Markers(hrvRatio = 0.75)))
        // 60 effort + 25 symptoms + 15 * 30 markers
        assertEquals(60.0 + 25.0 + 0.15 * 30.0, withMarkers.score, 1e-9)
    }

    @Test fun symptomsLowerTheSymptomPart() {
        assertEquals(100.0, CerebralScore.symptomPart(emptyList()), 1e-9)
        assertEquals(100.0 - 3 * 6.0 - 2 * 6.0, CerebralScore.symptomPart(listOf(3, 2)), 1e-9)
        assertEquals(0.0, CerebralScore.symptomPart(List(10) { 5 }), 1e-9)
    }

    @Test fun contributionsAddUpToTheScoreGapForHabits() {
        val r = CerebralScore.day(CerebralScore.DayInput("d", listOf(h("a", 3, 1.0), h("b", 1, 0.0)), emptyList(), emptyList(), CerebralScore.Markers()))
        val helped = r.contributions.filter { it.points > 0 }.sumOf { it.points }
        val held = r.contributions.filter { it.points < 0 }.sumOf { it.points }
        val we = 0.60 / 0.85
        assertEquals(we * 75.0, helped, 1e-6)
        assertEquals(-we * 25.0, held, 1e-6)
    }
}
