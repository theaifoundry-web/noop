package com.noop.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SleepTimingTest {
    @Test fun regularScheduleScoresFull() {
        val bed = listOf(23 * 60, 23 * 60 + 5, 22 * 60 + 55, 23 * 60)
        val wake = listOf(7 * 60, 7 * 60 + 10, 6 * 60 + 55, 7 * 60)
        assertEquals(1.0, SleepTiming.timingConsistency(bed, wake)!!, 1e-9)
    }

    @Test fun midnightWrapIsNotTwentyThreeHours() {
        val sd = SleepTiming.circularSdMinutes(listOf(23 * 60 + 30, 30, 23 * 60 + 30, 30))!!
        assertTrue(sd in 25.0..35.0)
        assertEquals(0, SleepTiming.circularMeanMinute(listOf(23 * 60 + 30, 30)))
    }

    @Test fun sameDurationDifferentTimesIsIrregular() {
        // 8 h every night but bedtime swings 23:00 <-> 03:00: the old duration measure called this perfect.
        val bed = listOf(23 * 60, 3 * 60, 23 * 60, 3 * 60, 23 * 60, 3 * 60)
        val wake = listOf(7 * 60, 11 * 60, 7 * 60, 11 * 60, 7 * 60, 11 * 60)
        assertTrue(SleepTiming.timingConsistency(bed, wake)!! < 0.1)
        assertEquals(1.0, VitalityEngine.sleepConsistency(List(6) { 8.0 })!!, 1e-9)
    }

    @Test fun needsThreeNights() {
        assertNull(SleepTiming.timingConsistency(listOf(1, 2), listOf(3, 4)))
    }

    @Test fun windDown() {
        val samples = (0 until 30).map { (1000L - 1800 + it * 60) to 70 }
        assertEquals(70.0, SleepTiming.preSleepHr(samples, 1000L)!!, 0.0)
        assertNull(SleepTiming.preSleepHr(samples.take(5), 1000L))
        assertEquals(1.0, SleepTiming.windDownCredit(70.0, 56.0)!!, 1e-9)   // 20% fall
        assertEquals(0.5, SleepTiming.windDownCredit(70.0, 63.0)!!, 1e-9)   // 10% fall
        assertEquals(0.0, SleepTiming.windDownCredit(70.0, 68.0)!!, 1e-9)   // ~3% fall
        assertNull(SleepTiming.windDownCredit(null, 55.0))
    }
}
