package com.noop.ui

import com.noop.analytics.HrZones
import com.noop.data.HrSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the live zone-goal funnel the live-workout screen (countdown) and the ViewModel (goal-reached buzz)
 * both read, so the "left" figure and the buzz agree on when the goal is met.
 */
class WorkoutZoneGoalTest {

    // HRmax 200: Zone 2 is [120, 140), Zone 3 is [140, 160).
    private val zoneSet = HrZones.zones(maxHR = 200.0)

    private fun series(startTs: Long, seconds: Int, bpm: Int) =
        (0 until seconds).map { HrSample(deviceId = "d", ts = startTs + it, bpm = bpm) }

    @Test
    fun countsSecondsInTheGoalZoneOnly() {
        val samples = series(0, 600, 130) + series(600, 300, 150)
        val time = WorkoutZoneGoal.timeInZone(samples, zoneSet)
        val p = WorkoutZoneGoal.progress(time, ZoneGoal(zone = 2, minutes = 30))
        assertEquals(600L, p.doneSeconds)
        assertEquals(1200L, p.remainingSeconds)
        assertFalse(p.reached)
        assertEquals(1f / 3f, p.fraction, 0.001f)
    }

    @Test
    fun reachedOnceTheTargetIsMetAndRemainingNeverGoesNegative() {
        val time = WorkoutZoneGoal.timeInZone(series(0, 400, 130), zoneSet)
        val p = WorkoutZoneGoal.progress(time, ZoneGoal(zone = 2, minutes = 5))
        assertTrue(p.reached)
        assertEquals(0L, p.remainingSeconds)
        assertEquals(1f, p.fraction, 0f)
    }

    @Test
    fun noSamplesMeansNothingDone() {
        val time = WorkoutZoneGoal.timeInZone(emptyList(), zoneSet)
        val p = WorkoutZoneGoal.progress(time, WorkoutZoneGoal.default)
        assertEquals(0L, p.doneSeconds)
        assertEquals(30 * 60L, p.remainingSeconds)
    }

    @Test
    fun sanitizeClampsZoneAndSnapsMinutes() {
        assertEquals(ZoneGoal(5, 240), WorkoutZoneGoal.sanitize(9, 999))
        assertEquals(ZoneGoal(1, 5), WorkoutZoneGoal.sanitize(0, 2))
        assertEquals(ZoneGoal(2, 30), WorkoutZoneGoal.sanitize(2, 33))
    }
}
