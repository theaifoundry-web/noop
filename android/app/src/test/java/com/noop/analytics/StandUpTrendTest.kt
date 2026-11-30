package com.noop.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

class StandUpTrendTest {
    private val zone: ZoneId = ZoneOffset.UTC

    private fun at(day: String, hour: Int = 7): Long =
        LocalDate.parse(day).atStartOfDay(zone).plusHours(hour.toLong()).toEpochSecond()

    private fun p(day: String, rise: Double, peak: Double? = null, hour: Int = 7) =
        StandUpTrend.Point(at(day, hour), rise, peak)

    @Test
    fun daily_averagesTwoChecksOnOneMorning() {
        val b = StandUpTrend.buckets(listOf(p("2026-11-02", 10.0, 20.0), p("2026-11-02", 14.0, null, hour = 8), p("2026-11-03", 20.0)),
            StandUpTrend.Period.DAILY, zone)
        assertEquals(2, b.size)
        assertEquals(12.0, b[0].meanRise, 1e-9)
        assertEquals(20.0, b[0].meanPeak!!, 1e-9)
        assertEquals(14.0, b[0].maxRise, 1e-9)
        assertEquals(2, b[0].count)
        assertEquals("2 Nov", b[0].label)
        assertNull(b[1].meanPeak)
    }

    @Test
    fun weekly_startsOnMonday_andMonthly_onTheFirst() {
        // 2026-11-01 is a Sunday, 11-02 a Monday, 11-08 a Sunday.
        val pts = listOf(p("2026-11-01", 10.0), p("2026-11-02", 20.0), p("2026-11-08", 30.0), p("2026-12-01", 5.0))
        val w = StandUpTrend.buckets(pts, StandUpTrend.Period.WEEKLY, zone)
        assertEquals(listOf("2026-10-26", "2026-11-02", "2026-11-30"), w.map { it.start.toString() })
        assertEquals(25.0, w[1].meanRise, 1e-9)
        assertEquals("w/c 2 Nov", w[1].label)
        val m = StandUpTrend.buckets(pts, StandUpTrend.Period.MONTHLY, zone)
        assertEquals(listOf("2026-11-01", "2026-12-01"), m.map { it.start.toString() })
        assertEquals(20.0, m[0].meanRise, 1e-9)
        assertEquals("Dec 26", m[1].label)
    }

    @Test
    fun keepsOnlyTheNewestBuckets_andLeavesEmptyOnesOut() {
        val pts = (1..40).map { p(LocalDate.parse("2026-01-01").plusDays(it * 2L).toString(), it.toDouble()) }
        val d = StandUpTrend.buckets(pts, StandUpTrend.Period.DAILY, zone)
        assertEquals(30, d.size)
        assertEquals(40.0, d.last().meanRise, 1e-9)
        assertEquals(11.0, d.first().meanRise, 1e-9)
    }

    @Test
    fun change_isNewestMinusPrevious() {
        val b = StandUpTrend.buckets(listOf(p("2026-11-02", 10.0), p("2026-11-03", 16.0)), StandUpTrend.Period.DAILY, zone)
        assertEquals(6.0, StandUpTrend.change(b)!!, 1e-9)
        assertNull(StandUpTrend.change(b.take(1)))
        assertEquals(emptyList<StandUpTrend.Bucket>(), StandUpTrend.buckets(emptyList(), StandUpTrend.Period.WEEKLY, zone))
    }

    @Test
    fun pair_matchesPeakAndLyingFromTheSameCheck() {
        val t1 = at("2026-11-02"); val t2 = at("2026-11-03")
        val pts = StandUpTrend.pair(
            rises = listOf(t2 to 18.0, t1 to 12.0),
            peaks = listOf(t1 to 25.0, t2 + 3000 to 99.0),
            lying = listOf(t1 + 5 to 58.0),
        )
        assertEquals(listOf(t1, t2), pts.map { it.takenAt })
        assertEquals(25.0, pts[0].peak!!, 1e-9)
        assertEquals(58.0, pts[0].lyingHr!!, 1e-9)
        assertNull(pts[1].peak)
    }
}
