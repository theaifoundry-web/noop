package com.noop.ui

import java.util.Locale

/**
 * Fork: the ONE resolver for "today's stress", so the Stress hero, its Stress tile, the trend's "Today"
 * figure, today's point on the trend and the Today card cannot disagree.
 *
 * Two different measurements used to share the name. [StressModel.score] is a MORNING read: last night's
 * resting HR and HRV against the 30-day baseline. The intraday timeline is the DAYTIME read: each waking
 * hour's heart rate against your calm level. On a well-recovered night followed by a tense day the first
 * said 0.0 LOW while the second averaged 2.2 with five high hours, on the same screen.
 *
 * Rule: once the day has [MIN_DAYTIME_HOURS] scored waking hours, today's stress IS the daytime average
 * (the same `dayMean` the timeline header prints). Before that, the morning read stands in, and every
 * surface says it is the morning read.
 */
internal object StressToday {
    const val MIN_DAYTIME_HOURS = 2

    enum class Source { DAYTIME, MORNING }

    data class Reading(val score: Double, val band: StressBand, val source: Source, val hours: Int) {
        /** "so far today, 7 waking hours" or "this morning, from last night". */
        val basis: String
            get() = if (source == Source.DAYTIME) "average of $hours waking hour${if (hours == 1) "" else "s"} so far today"
            else "this morning, from last night's resting HR and HRV"
        val scoreText: String get() = String.format(Locale.US, "%.1f", score)
    }

    fun resolve(morningScore: Double?, dayMean: Double?, scoredHours: Int): Reading? {
        if (dayMean != null && dayMean.isFinite() && scoredHours >= MIN_DAYTIME_HOURS) {
            val s = dayMean.coerceIn(0.0, 3.0)
            return Reading(s, StressBand.forScore(s), Source.DAYTIME, scoredHours)
        }
        val m = morningScore?.takeIf { it.isFinite() }?.coerceIn(0.0, 3.0) ?: return null
        return Reading(m, StressBand.forScore(m), Source.MORNING, 0)
    }

    /**
     * The trend with today's point set to [reading] when it is a daytime read, so the chart's last point
     * and the "Today" figure under it are the same number. [today] is the local day key (yyyy-MM-dd).
     */
    fun trendWithToday(trend: List<StressModel.TrendPoint>, reading: Reading?, today: String): List<StressModel.TrendPoint> {
        if (reading == null || reading.source != Source.DAYTIME) return trend
        val point = StressModel.TrendPoint(today, reading.score)
        return if (trend.lastOrNull()?.day == today) trend.dropLast(1) + point else trend + point
    }

    /** One plain line for a daytime read: how much of the day ran high, and what last night said. */
    fun daytimeExplanation(reading: Reading, highHours: Int, calmHours: Int, morning: StressModel?): String {
        val night = morning?.let { m ->
            val calmNight = m.band == StressBand.Low
            if (calmNight) " Last night's resting HR and HRV looked well recovered, so this is load from the day itself, not poor recovery."
            else if (m.band == StressBand.High) " Last night's resting HR and HRV were also off baseline, so go easy."
            else ""
        } ?: ""
        val hours = reading.hours
        return when (reading.band) {
            StressBand.High -> "Your heart rate has run well above your calm level for $highHours of $hours waking hours today." + night +
                " A few minutes of slow breathing or an easy walk can bring it down."
            StressBand.Medium -> "A moderately loaded day so far: $highHours of $hours waking hours ran high and $calmHours were calm." + night
            StressBand.Low -> "A calm day so far: $calmHours of $hours waking hours sat at your calm level." +
                (if (highHours > 0) " $highHours ran high." else "")
        }
    }
}
