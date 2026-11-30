package com.noop.analytics

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/**
 * Fork: groups saved morning stand-up checks into daily, weekly or monthly buckets for the stand-up
 * detail screen. Pure and database-free. Each bucket is the mean of the checks taken inside it, so two
 * checks on one morning count once per day, and a week with one check is not weighed as seven.
 */
object StandUpTrend {

    enum class Period(val label: String) { DAILY("Daily"), WEEKLY("Weekly"), MONTHLY("Monthly") }

    /** One saved check: when it was taken, how far heart rate stayed up, and the first-minute peak. */
    data class Point(val takenAt: Long, val rise: Double, val peak: Double?, val lyingHr: Double? = null)

    data class Bucket(
        val start: LocalDate,
        val label: String,
        val meanRise: Double,
        val meanPeak: Double?,
        val maxRise: Double,
        val count: Int,
    )

    /** How many buckets each period shows: a month of days, a quarter of weeks, a year of months. */
    fun limit(period: Period): Int = when (period) {
        Period.DAILY -> 30
        Period.WEEKLY -> 12
        Period.MONTHLY -> 12
    }

    /** The first day of the bucket [day] falls in. Weeks start on Monday (ISO). */
    fun bucketStart(day: LocalDate, period: Period): LocalDate = when (period) {
        Period.DAILY -> day
        Period.WEEKLY -> day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        Period.MONTHLY -> day.withDayOfMonth(1)
    }

    private val DAY = DateTimeFormatter.ofPattern("d MMM", Locale.US)
    private val MONTH = DateTimeFormatter.ofPattern("MMM yy", Locale.US)

    fun label(start: LocalDate, period: Period): String = when (period) {
        Period.DAILY -> start.format(DAY)
        Period.WEEKLY -> "w/c " + start.format(DAY)
        Period.MONTHLY -> start.format(MONTH)
    }

    /**
     * Buckets with at least one check, oldest first, keeping only the newest [limit] of them. Buckets
     * with no check are left out rather than drawn as zero, since no check is not a zero rise.
     */
    fun buckets(points: List<Point>, period: Period, zone: ZoneId, limit: Int = limit(period)): List<Bucket> {
        if (points.isEmpty()) return emptyList()
        val grouped = points.groupBy { bucketStart(Instant.ofEpochSecond(it.takenAt).atZone(zone).toLocalDate(), period) }
        return grouped.entries.sortedBy { it.key }.takeLast(limit).map { (start, ps) ->
            val peaks = ps.mapNotNull { it.peak }
            Bucket(
                start = start,
                label = label(start, period),
                meanRise = ps.map { it.rise }.average(),
                meanPeak = if (peaks.isEmpty()) null else peaks.average(),
                maxRise = ps.maxOf { it.rise },
                count = ps.size,
            )
        }
    }

    /**
     * The change from the previous bucket to the newest one, in bpm, or null with fewer than two
     * buckets. Positive means the rise on standing is getting bigger.
     */
    fun change(buckets: List<Bucket>): Double? =
        if (buckets.size < 2) null else buckets.last().meanRise - buckets[buckets.size - 2].meanRise

    /**
     * Pairs the saved "stays up" rows with their first-minute peak and lying rows. All rows from one
     * check share a timestamp; the 10-minute window tolerates older saves that did not.
     */
    fun pair(
        rises: List<Pair<Long, Double>>,
        peaks: List<Pair<Long, Double>>,
        lying: List<Pair<Long, Double>> = emptyList(),
    ): List<Point> = rises.sortedBy { it.first }.map { (t, v) ->
        fun near(xs: List<Pair<Long, Double>>) = xs.filter { kotlin.math.abs(it.first - t) < 600 }
            .minByOrNull { kotlin.math.abs(it.first - t) }?.second
        Point(takenAt = t, rise = v, peak = near(peaks), lyingHr = near(lying))
    }
}
