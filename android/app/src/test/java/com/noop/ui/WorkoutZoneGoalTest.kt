package com.noop.ui

import com.noop.analytics.HrZones
import com.noop.data.HrSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the live zone-goal funnel the live-workout screen (rows and countdown) and the ViewModel
 * (goal-reached buzz) both read: every second of active workout time lands in exactly one row, the rows
 * sum to the workout clock, and the goal is met when the clock says so.
 */
class WorkoutZoneGoalTest {

    // HRmax 200: Zone 1 is [100, 120), Zone 2 [120, 140), Zone 3 [140, 160). Under 100 is below Zone 1.
    private val zoneSet = HrZones.zones(maxHR = 200.0)

    private val start = 1_700_000_000_000L
    private val startS = start / 1000

    private fun s(offsetS: Long, bpm: Int) = HrSample(deviceId = "d", ts = startS + offsetS, bpm = bpm)

    private fun series(fromS: Long, seconds: Int, bpm: Int, everyS: Int = 1) =
        (0 until seconds step everyS).map { s(fromS + it, bpm) }

    private fun live(
        samples: List<HrSample>,
        nowOffsetS: Long,
        pausedAtOffsetS: Long? = null,
        pausedDurationMs: Long = 0L,
        pauses: List<WorkoutPauseSpan> = emptyList(),
    ) = WorkoutZoneGoal.liveTimeInZone(
        samples = samples, zoneSet = zoneSet, startMs = start, nowMs = start + nowOffsetS * 1000,
        pausedAtMs = pausedAtOffsetS?.let { start + it * 1000 }, pausedDurationMs = pausedDurationMs,
        pauses = pauses,
    )

    private fun clock(nowOffsetS: Long, pausedAtOffsetS: Long? = null, pausedDurationMs: Long = 0L) =
        ActiveWorkoutClock.activeElapsedSeconds(
            startMs = start, pausedAtMs = pausedAtOffsetS?.let { start + it * 1000 },
            pausedDurationMs = pausedDurationMs, nowMs = start + nowOffsetS * 1000,
        )

    /** The reported bug: a steady Zone 2 heart rate only produces a sample when the value changes, so the
     *  live stream mixes 1 s gaps with longer ones. The old median-capped accounting credited every long gap
     *  as the (1 s) median, so 30 min held in Zone 2 showed as about 11 min. */
    @Test
    fun sparseSteadyZone2CountsTheWholeSession() {
        // Gaps of 1, 1, 1 then 8 s, repeated for 30 min, all in Zone 2.
        val samples = ArrayList<HrSample>()
        var t = 0L
        val gaps = longArrayOf(1, 1, 1, 8)
        var i = 0
        while (t < 1800) { samples.add(s(t, 130)); t += gaps[i++ % gaps.size] }
        val time = live(samples, nowOffsetS = 1800)
        assertEquals(1800L, time.secondsInZone(2))
        assertEquals(1800L, time.total)
        // And the old helper shows why the screen lagged: it counted little more than a third of it.
        val old = HrZones.timeInZone(samples, zoneSet).secondsInZone(2)
        assertTrue("old accounting undercounted: $old", old < 800.0)
    }

    @Test
    fun irregularGapsStillSumToTheClock() {
        // Gaps of 1, 3, 7, 2 and 11 s, switching zones, then nothing new for 20 s until now.
        val samples = listOf(s(0, 95), s(1, 110), s(4, 130), s(11, 150), s(13, 130), s(24, 125))
        val time = live(samples, nowOffsetS = 44)
        assertEquals(1L, time.belowZone1)
        assertEquals(3L, time.secondsInZone(1))
        assertEquals(7L + 31L, time.secondsInZone(2))   // 4..11, then 13..44
        assertEquals(2L, time.secondsInZone(3))
        assertEquals(0L, time.noReading)
        assertEquals(clock(44), time.total)
    }

    @Test
    fun rowsAlwaysSumToTheClockAtSubSecondNow() {
        val samples = listOf(s(0, 105), s(2, 135), s(5, 155))
        for (nowMs in listOf(5_400L, 7_999L, 12_001L, 60_500L)) {
            val now = start + nowMs
            val time = WorkoutZoneGoal.liveTimeInZone(samples, zoneSet, startMs = start, nowMs = now)
            val expected = ActiveWorkoutClock.activeElapsedSeconds(start, null, 0L, now)
            assertEquals("at +$nowMs ms", expected, time.total)
        }
    }

    @Test
    fun timeBeforeTheFirstReadingIsNoReadingNotAZone() {
        val time = live(series(8, 52, 130), nowOffsetS = 60)
        assertEquals(8L, time.noReading)
        assertEquals(52L, time.secondsInZone(2))
        assertEquals(60L, time.total)
    }

    @Test
    fun aStaleReadingStopsCountingTowardItsZone() {
        // One reading, then the strap goes quiet for 10 minutes.
        val time = live(listOf(s(0, 130)), nowOffsetS = 600)
        assertEquals(WorkoutZoneGoal.STALE_READING_MS / 1000, time.secondsInZone(2))
        assertEquals(600L - WorkoutZoneGoal.STALE_READING_MS / 1000, time.noReading)
        assertEquals(600L, time.total)
    }

    @Test
    fun completedPauseIsLeftOut() {
        // Zone 2 for 0..300, paused 300..900 (no samples), Zone 3 from 900 to 1200.
        val samples = series(0, 300, 130, everyS = 4) + series(900, 300, 150, everyS = 4)
        val pause = WorkoutPauseSpan(start + 300_000, start + 900_000)
        val time = live(samples, nowOffsetS = 1200, pausedDurationMs = 600_000, pauses = listOf(pause))
        assertEquals(300L, time.secondsInZone(2))
        assertEquals(300L, time.secondsInZone(3))
        assertEquals(clock(1200, pausedDurationMs = 600_000), time.total)
    }

    @Test
    fun openPauseFreezesTheRowsWithTheClock() {
        val samples = series(0, 120, 130, everyS = 3)
        val atPause = live(samples, nowOffsetS = 120, pausedAtOffsetS = 120)
        val later = live(samples, nowOffsetS = 400, pausedAtOffsetS = 120)
        assertEquals(120L, atPause.secondsInZone(2))
        assertEquals(atPause, later)
    }

    @Test
    fun missingPauseSpansStillSumToTheClock() {
        // A session restored from an older snapshot knows the paused total but not when it happened.
        val samples = series(0, 300, 130, everyS = 2) + series(900, 300, 150, everyS = 2)
        val time = live(samples, nowOffsetS = 1200, pausedDurationMs = 600_000)
        assertEquals(clock(1200, pausedDurationMs = 600_000), time.total)
    }

    @Test
    fun goalProgressReadsTheLiveTally() {
        val time = live(series(0, 600, 130, everyS = 6) + series(600, 300, 150, everyS = 6), nowOffsetS = 900)
        val p = WorkoutZoneGoal.progress(time, ZoneGoal(zone = 2, minutes = 30))
        assertEquals(600L, p.doneSeconds)
        assertEquals(1200L, p.remainingSeconds)
        assertFalse(p.reached)
        assertEquals(1f / 3f, p.fraction, 0.001f)
    }

    @Test
    fun reachedOnceTheTargetIsMetAndRemainingNeverGoesNegative() {
        val time = live(series(0, 400, 130, everyS = 10), nowOffsetS = 400)
        val p = WorkoutZoneGoal.progress(time, ZoneGoal(zone = 2, minutes = 5))
        assertTrue(p.reached)
        assertEquals(0L, p.remainingSeconds)
        assertEquals(1f, p.fraction, 0f)
    }

    @Test
    fun noSamplesMeansNothingDoneButTheTimeIsStillShown() {
        val time = live(emptyList(), nowOffsetS = 90)
        val p = WorkoutZoneGoal.progress(time, WorkoutZoneGoal.default)
        assertEquals(0L, p.doneSeconds)
        assertEquals(30 * 60L, p.remainingSeconds)
        assertEquals(90L, time.noReading)
    }

    @Test
    fun sanitizeClampsZoneAndSnapsMinutes() {
        assertEquals(ZoneGoal(5, 240), WorkoutZoneGoal.sanitize(9, 999))
        assertEquals(ZoneGoal(1, 5), WorkoutZoneGoal.sanitize(0, 2))
        assertEquals(ZoneGoal(2, 30), WorkoutZoneGoal.sanitize(2, 33))
    }
}
