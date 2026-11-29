package com.noop.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fork: one resolver for today's stress, so the hero, tiles, trend and Today card agree. */
class StressTodayTest {
    @Test fun daytimeAverageWinsOnceThereAreTwoHours() {
        // The reported day: a calm morning read (0.0) against a tense daytime (avg 2.2 over 7 hours).
        val r = StressToday.resolve(morningScore = 0.0, dayMean = 2.2, scoredHours = 7)!!
        assertEquals(StressToday.Source.DAYTIME, r.source)
        assertEquals(2.2, r.score, 1e-9)
        assertEquals(StressBand.High, r.band)
        assertEquals("2.2", r.scoreText)
        assertTrue(r.basis.contains("7 waking hours"))
    }

    @Test fun morningReadStandsInEarlyInTheDay() {
        val r = StressToday.resolve(morningScore = 0.4, dayMean = 2.9, scoredHours = 1)!!
        assertEquals(StressToday.Source.MORNING, r.source)
        assertEquals(0.4, r.score, 1e-9)
        assertNull(StressToday.resolve(null, null, 0))
        assertEquals(StressToday.Source.DAYTIME, StressToday.resolve(null, 1.2, 2)!!.source)
    }

    @Test fun trendEndsOnTheSameNumber() {
        val trend = listOf(StressModel.TrendPoint("2026-11-28", 1.1), StressModel.TrendPoint("2026-11-29", 0.0))
        val r = StressToday.resolve(0.0, 2.2, 7)
        val out = StressToday.trendWithToday(trend, r, "2026-11-29")
        assertEquals(2, out.size)
        assertEquals(2.2, out.last().value, 1e-9)
        // Today not on the trend yet: appended.
        val appended = StressToday.trendWithToday(trend.dropLast(1), r, "2026-11-29")
        assertEquals("2026-11-29", appended.last().day)
        // A morning read leaves the trend alone (its last point already is the morning read).
        val morning = StressToday.resolve(0.0, null, 0)
        assertEquals(trend, StressToday.trendWithToday(trend, morning, "2026-11-29"))
    }

    @Test fun bandWordsMatchTimeInBand() {
        assertEquals("CALM", StressBand.forScore(0.5).title)
        assertEquals("MODERATE", StressBand.forScore(1.5).title)
        assertEquals("HIGH", StressBand.forScore(2.5).title)
    }
}
