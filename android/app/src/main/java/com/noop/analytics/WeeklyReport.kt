package com.noop.analytics

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Fork: a weekly report (Monday to Sunday). This week's averages against last week's, what went well,
 * and up to four concrete things to change next week, chosen by simple published-guidance rules. Pure
 * Kotlin so it is unit-tested; the store and loader live in [WeeklyReportStore].
 */
data class WeeklyReport(
    val weekStart: String,
    val weekEnd: String,
    val generatedAt: Long,
    val lines: List<Line>,
    val wins: List<String>,
    val nextWeek: List<String>,
    val daysWithData: Int,
) {
    data class Line(
        val key: String,
        val label: String,
        val value: Double?,
        val previous: Double?,
        val unit: String,
        /** true = up is good, false = down is good, null = neutral. */
        val upIsGood: Boolean?,
        val decimals: Int = 0,
    ) {
        val change: Double? get() = if (value != null && previous != null) value - previous else null
        fun fmt(v: Double): String = if (decimals == 0) v.roundToInt().toString() else String.format(java.util.Locale.US, "%.${decimals}f", v)
        /** +1 better, −1 worse, 0 about the same or unknown. */
        val verdict: Int get() {
            val c = change ?: return 0
            val good = upIsGood ?: return 0
            val tol = when (decimals) { 0 -> 0.5; 1 -> 0.05; else -> 0.005 } + abs(previous ?: 0.0) * 0.02
            if (abs(c) <= tol) return 0
            return if ((c > 0) == good) 1 else -1
        }
    }

    fun plainText(): String = buildString {
        lines.forEach { l ->
            append("- ${l.label}: ${l.value?.let { l.fmt(it) } ?: "—"} ${l.unit}")
            l.previous?.let { append(" (last week ${l.fmt(it)})") }
            append("\n")
        }
        if (wins.isNotEmpty()) append("Went well: ${wins.joinToString("; ")}\n")
        if (nextWeek.isNotEmpty()) append("For next week: ${nextWeek.joinToString("; ")}\n")
    }
}

object WeeklyReportBuilder {

    data class Day(
        val day: String,
        val recovery: Double? = null,
        val sleepScore: Double? = null,
        val sleepHours: Double? = null,
        val consistency: Double? = null,
        val windDown: Double? = null,
        val restingHr: Double? = null,
        val hrv: Double? = null,
        val strain: Double? = null,
        val steps: Double? = null,
        val kcal: Double? = null,
        val proteinG: Double? = null,
        val waterMl: Double? = null,
    )

    data class Targets(val waterMl: Double, val proteinG: Double, val kcal: Double, val sleepNeedHours: Double)

    data class Body(
        val weightStart: Double? = null, val weightEnd: Double? = null,
        val bodyFatStart: Double? = null, val bodyFatEnd: Double? = null,
        val scaleUploads: Int = 0,
        val standUpRise: Double? = null,
        val bodyAge: Double? = null,
        val chronoAge: Int? = null,
    )

    private fun avg(xs: List<Double?>): Double? = xs.filterNotNull().takeIf { it.isNotEmpty() }?.average()

    fun build(weekStart: String, weekEnd: String, thisWeek: List<Day>, lastWeek: List<Day>, t: Targets, body: Body, nowSec: Long): WeeklyReport {
        fun line(key: String, label: String, unit: String, upIsGood: Boolean?, decimals: Int = 0, sel: (Day) -> Double?) =
            WeeklyReport.Line(key, label, avg(thisWeek.map(sel)), avg(lastWeek.map(sel)), unit, upIsGood, decimals)

        val waterDays = thisWeek.count { (it.waterMl ?: 0.0) >= t.waterMl && t.waterMl > 0 }
        val waterDaysPrev = lastWeek.count { (it.waterMl ?: 0.0) >= t.waterMl && t.waterMl > 0 }
        val loggedFoodDays = thisWeek.count { (it.kcal ?: 0.0) > 0 }
        val lines = buildList {
            add(line("recovery", "Recovery", "%", true) { it.recovery })
            add(line("sleep_score", "Sleep score", "/100", true) { it.sleepScore })
            add(line("sleep_h", "Time asleep", "h", true, 1) { it.sleepHours })
            add(line("regularity", "Bed and wake regularity", "%", true) { d -> d.consistency?.let { it * 100 } })
            add(line("wind_down", "Heart-rate wind-down before sleep", "%", true) { d -> d.windDown?.let { it * 100 } })
            add(line("rhr", "Sleeping resting heart rate", "bpm", false) { it.restingHr })
            add(line("hrv", "Heart-rate variability", "ms", true) { it.hrv })
            add(line("strain", "Daily effort", "", null, 1) { it.strain })
            add(line("steps", "Steps a day", "", true) { it.steps })
            add(WeeklyReport.Line("water_days", "Days water target met", waterDays.toDouble(), waterDaysPrev.toDouble(), "of 7", true))
            if (loggedFoodDays > 0) {
                add(WeeklyReport.Line("kcal", "Calories (days logged)", avg(thisWeek.map { d -> d.kcal?.takeIf { it > 0 } }),
                    avg(lastWeek.map { d -> d.kcal?.takeIf { it > 0 } }), "kcal", null))
                add(WeeklyReport.Line("protein", "Protein (days logged)", avg(thisWeek.map { d -> d.proteinG?.takeIf { (d.kcal ?: 0.0) > 0 } }),
                    avg(lastWeek.map { d -> d.proteinG?.takeIf { (d.kcal ?: 0.0) > 0 } }), "g", true))
            }
            if (body.weightEnd != null) add(WeeklyReport.Line("weight", "Weight (scale)", body.weightEnd, body.weightStart, "kg", null, 1))
            if (body.bodyFatEnd != null) add(WeeklyReport.Line("body_fat", "Body fat (scale)", body.bodyFatEnd, body.bodyFatStart, "%", false, 1))
            if (body.standUpRise != null) add(WeeklyReport.Line("standup", "Stand-up heart rate rise", body.standUpRise, null, "bpm", false))
            if (body.bodyAge != null) add(WeeklyReport.Line("body_age", "Fitness Age", body.bodyAge, null, "yrs", false, 0))
        }.filter { it.value != null }

        val wins = lines.filter { it.verdict > 0 }
            .sortedByDescending { abs(it.change ?: 0.0) / (abs(it.previous ?: 1.0).coerceAtLeast(1.0)) }
            .take(3)
            .map { l -> "${l.label} ${if ((l.change ?: 0.0) > 0) "up" else "down"} to ${l.fmt(l.value!!)}${if (l.unit.isNotBlank() && l.unit != "of 7") " ${l.unit}" else if (l.unit == "of 7") " of 7" else ""}" }

        val next = ArrayList<String>()
        val sleepH = avg(thisWeek.map { it.sleepHours })
        val cons = avg(thisWeek.map { it.consistency })
        val wind = avg(thisWeek.map { it.windDown })
        val steps = avg(thisWeek.map { it.steps })
        val protein = avg(thisWeek.map { d -> d.proteinG?.takeIf { (d.kcal ?: 0.0) > 0 } })
        val rhrNow = avg(thisWeek.map { it.restingHr }); val rhrPrev = avg(lastWeek.map { it.restingHr })
        if (sleepH != null && sleepH < t.sleepNeedHours - 0.5) {
            val mins = ((t.sleepNeedHours - sleepH) * 60).roundToInt().coerceAtMost(60)
            next += "Get to bed about $mins minutes earlier: you averaged ${String.format(java.util.Locale.US, "%.1f", sleepH)} h against a need of ${String.format(java.util.Locale.US, "%.1f", t.sleepNeedHours)} h."
        }
        if (cons != null && cons < 0.6) next += "Keep your wake-up time within 30 minutes every day, weekends included. Regular timing was the weakest part of your sleep score."
        if (wind != null && wind < 0.5) next += "Help your heart rate settle before bed: last meal about 3 hours before, no hard exercise in the last 2 hours, dim lights for the last 2–3."
        if (body.standUpRise != null && body.standUpRise >= 30) next += "Your stand-up heart-rate rise was 30 bpm or more. Repeat the check on 3 mornings and show the trend to your doctor."
        if (t.waterMl > 0 && waterDays < 5) next += "Hit your water target on at least 5 days: front-load it with 500 ml on waking and turn on band water reminders."
        if (protein != null && t.proteinG > 0 && protein < t.proteinG * 0.85) next += "Add protein at breakfast: you averaged ${protein.roundToInt()} g against ${t.proteinG.roundToInt()} g."
        if (steps != null && steps < 7000) next += "Add a 15-minute walk after one meal a day (about 1,500 steps). Steps averaged ${steps.roundToInt()}."
        if (rhrNow != null && rhrPrev != null && rhrNow - rhrPrev >= 3) next += "Resting heart rate rose ${(rhrNow - rhrPrev).roundToInt()} bpm: favour easier days, fluids and sleep until it settles."
        if (body.scaleUploads == 0) next += "Upload your smart-scale report once this week (same time of day, before eating)."
        if (next.isEmpty()) next += "Keep the same routine: everything was on track this week."

        return WeeklyReport(weekStart, weekEnd, nowSec, lines, wins, next.take(4), thisWeek.count { it.sleepHours != null || it.recovery != null })
    }
}
