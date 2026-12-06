package com.noop.analytics

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Fork: sleep TIMING regularity and the pre-sleep ("wind-down") heart rate, both used by [RestScorer].
 *
 * Regularity: how much your bedtime and wake time move from night to night, as the circular standard
 * deviation of each (so 23:30 and 00:30 are one hour apart, not 23). A spread of 15 minutes or less earns
 * full credit and 90 minutes or more earns none (bedtime SD over 90 min doubled cardiovascular risk in
 * MESA, Huang & Redline 2019; regularity out-predicted duration for mortality, Windred et al. 2024).
 *
 * Wind-down: the median heart rate in the 30 minutes before you fell asleep, against your sleeping
 * resting heart rate. A healthy night falls ~10–20%; a fall under 10% ("non-dipping") goes with lighter,
 * more broken sleep and higher cardiovascular risk. Credit is 0 at a 5% fall, half at 10%, full at 15%+.
 */
object SleepTiming {
    const val FULL_SD_MIN = 15.0
    const val ZERO_SD_MIN = 90.0
    const val MIN_NIGHTS = 3
    const val PRE_SLEEP_WINDOW_SEC = 30 * 60L
    const val MIN_PRE_SLEEP_SAMPLES = 10
    const val DIP_ZERO = 0.05
    const val DIP_FULL = 0.15

    /** Circular standard deviation (minutes) of clock times given as minutes after midnight. */
    fun circularSdMinutes(minutes: List<Int>): Double? {
        if (minutes.size < 2) return null
        val ang = minutes.map { it / 1440.0 * 2 * Math.PI }
        val c = ang.sumOf { cos(it) } / ang.size
        val s = ang.sumOf { sin(it) } / ang.size
        val r = sqrt(c * c + s * s).coerceIn(1e-12, 1.0)
        val sdRad = sqrt(-2 * ln(r))
        return sdRad / (2 * Math.PI) * 1440.0
    }

    /** Circular mean clock time (minutes after midnight), for display. */
    fun circularMeanMinute(minutes: List<Int>): Int? {
        if (minutes.isEmpty()) return null
        val ang = minutes.map { it / 1440.0 * 2 * Math.PI }
        val a = atan2(ang.sumOf { sin(it) }, ang.sumOf { cos(it) })
        val m = (a / (2 * Math.PI) * 1440.0).let { if (it < 0) it + 1440 else it }
        return m.toInt() % 1440
    }

    fun sdCredit(sdMin: Double): Double =
        ((ZERO_SD_MIN - sdMin) / (ZERO_SD_MIN - FULL_SD_MIN)).coerceIn(0.0, 1.0)

    /** Regularity 0..1 from bed and wake clock times (one per night, recent nights). Null under 3 nights. */
    fun timingConsistency(bedMinutes: List<Int>, wakeMinutes: List<Int>): Double? {
        if (bedMinutes.size < MIN_NIGHTS || wakeMinutes.size < MIN_NIGHTS) return null
        val b = circularSdMinutes(trimOutliers(bedMinutes)) ?: return null
        val w = circularSdMinutes(trimOutliers(wakeMinutes)) ?: return null
        return (sdCredit(b) + sdCredit(w)) / 2.0
    }

    /** Fork: from this many nights on, the most unusual tenth are left out of the regularity SD. */
    const val TRIM_MIN_NIGHTS = 7
    const val TRIM_FRACTION = 0.10

    /**
     * Fork (Dec 2026): drop the most unusual tenth of the nights (at least one, from [TRIM_MIN_NIGHTS] on)
     * before the SD. A standard deviation squares each gap, so over 28 nights a single night shifted by four
     * hours (a flight, a party, a night the band read badly) added about 45 minutes of SD by itself and
     * could take the whole regularity credit to zero. Fewer than [TRIM_MIN_NIGHTS] nights are used as is.
     */
    fun trimOutliers(minutes: List<Int>): List<Int> {
        if (minutes.size < TRIM_MIN_NIGHTS) return minutes
        val mean = circularMeanMinute(minutes) ?: return minutes
        fun gap(m: Int): Int { val d = ((m - mean) % 1440 + 1440) % 1440; return if (d > 720) 1440 - d else d }
        val drop = maxOf(1, kotlin.math.floor(minutes.size * TRIM_FRACTION).toInt())
        return minutes.sortedBy { gap(it) }.take(minutes.size - drop)
    }

    /** Median bpm in the 30 minutes before [onsetTs], or null with too few samples. */
    fun preSleepHr(samples: List<Pair<Long, Int>>, onsetTs: Long): Double? {
        val win = samples.filter { it.first in (onsetTs - PRE_SLEEP_WINDOW_SEC) until onsetTs && it.second in 30..200 }
            .map { it.second }.sorted()
        if (win.size < MIN_PRE_SLEEP_SAMPLES) return null
        return win[win.size / 2].toDouble()
    }

    /** Fractional fall from pre-sleep to sleeping resting heart rate. */
    fun dip(preSleepHr: Double, sleepingRhr: Double): Double? =
        if (preSleepHr <= 0 || sleepingRhr <= 0) null else (preSleepHr - sleepingRhr) / preSleepHr

    fun windDownCredit(preSleepHr: Double?, sleepingRhr: Double?): Double? {
        if (preSleepHr == null || sleepingRhr == null) return null
        val d = dip(preSleepHr, sleepingRhr) ?: return null
        return ((d - DIP_ZERO) / (DIP_FULL - DIP_ZERO)).coerceIn(0.0, 1.0)
    }
}
