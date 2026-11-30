package com.noop.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Fork: the two figures the "Looks like a workout" detail view states as facts. */
class AutoWorkoutDetailMathTest {

    @Test fun stepsPerMinuteOverTheWindow() {
        // 3,480 steps over 30 minutes = 116 a minute (brisk walking).
        assertEquals(116, autoWorkoutStepsPerMinute(3_480, 0L, 1_800L))
        // 4,650 steps over 30 minutes = 155 a minute (running).
        assertEquals(155, autoWorkoutStepsPerMinute(4_650, 1_000L, 2_800L))
    }

    @Test fun stepsPerMinuteNeedsStepsAndADuration() {
        assertNull(autoWorkoutStepsPerMinute(null, 0L, 1_800L))
        assertNull(autoWorkoutStepsPerMinute(0, 0L, 1_800L))
        assertNull(autoWorkoutStepsPerMinute(500, 1_800L, 1_800L))
    }

    @Test fun hardShareCountsZoneThreeAndUp() {
        assertEquals(0.5, autoWorkoutHardShare(listOf(5.0, 5.0, 4.0, 4.0, 2.0))!!, 1e-9)
        assertEquals(0.0, autoWorkoutHardShare(listOf(20.0, 8.0, 0.0, 0.0, 0.0))!!, 1e-9)
    }

    @Test fun hardShareNeedsZoneTime() {
        assertNull(autoWorkoutHardShare(null))
        assertNull(autoWorkoutHardShare(listOf(0.0, 0.0, 0.0, 0.0, 0.0)))
    }
}
