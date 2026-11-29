package com.noop.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Public [AnalyticsEngine.analyzeDay] contract for degenerate sleep-need inputs. The Swift twin uses
 * the same provided 30-second light-sleep session and asserts the same rounded Rest projection.
 */
class AnalyticsEngineSleepNeedFloorTest {
    private val profile = UserProfile(weightKg = 75.0, heightCm = 178.0, age = 30.0, sex = "male")
    private val day = "2025-06-10"
    private val sessionStart = 1_749_517_200L

    private fun rest(sleepNeedHours: Double): Double {
        val provided = DetectedSleep(
            start = sessionStart,
            end = sessionStart + 30L,
            efficiency = 1.0,
            stages = listOf(StageSegment(sessionStart, sessionStart + 30L, "light")),
            restingHR = null,
            avgHRV = null,
        )

        val result = AnalyticsEngine.analyzeDay(
            day = day,
            profile = profile,
            sleepNeedHours = sleepNeedHours,
            providedSleep = listOf(provided),
        ).rest
        assertNotNull(result)
        return result!!
    }

    // Fork: the research-anchored Rest credit curves changed the absolute numbers this test used to pin
    // (29.17 / 29.13 under the upstream curves), so it now pins the property it exists for: every sleep need
    // at or below the 0.1 h floor scores exactly like the floor, and a need just above it scores no higher.
    @Test
    fun sleepNeedUsesPointOneHourFloorAtAndAcrossBoundary() {
        val atFloor = rest(0.1)
        for (need in listOf(-1.0, 0.0, 0.099)) assertEquals("need $need", atFloor, rest(need), 0.0)
        assertTrue("just above the floor must not score higher", rest(0.101) <= atFloor)
    }
}
