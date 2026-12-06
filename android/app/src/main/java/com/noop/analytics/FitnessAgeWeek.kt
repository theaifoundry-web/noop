package com.noop.analytics

import com.noop.data.DailyMetric
import java.time.LocalDate

/**
 * Fork: Fitness Age is worked out every day from a rolling window of the last 7 COMPLETE days (ending
 * yesterday), so it moves daily but does not jump with one good or bad night. Every factor is a 7-day figure: median resting heart rate and HRV,
 * average sleep and steps, the week's cardio-fitness estimate, and the sleep regularity the Sleep score
 * used at the end of that week. The live screen, the coach and the stored weekly value all build their
 * inputs here, so they show one number.
 */
object FitnessAgeWeek {

    /** The last complete day before [today] (yesterday), which ends the rolling 7-day window. */
    fun weekEnd(today: LocalDate): LocalDate = today.minusDays(1)

    fun weekStart(end: LocalDate): LocalDate = end.minusDays(6)

    /** The days of [days] that fall in the week ending [end], oldest first. */
    fun daysIn(days: List<DailyMetric>, end: LocalDate): List<DailyMetric> {
        val from = weekStart(end).toString(); val to = end.toString()
        return days.filter { it.day in from..to }.sortedBy { it.day }
    }

    /**
     * The Sleep score's regularity on the latest day of the week that has one. [byDay] maps a day to the
     * regularity (0–1) stored for that night's score.
     */
    fun regularityAt(byDay: Map<String, Double>, end: LocalDate): Double? {
        val from = weekStart(end).toString(); val to = end.toString()
        return byDay.filterKeys { it in from..to }.maxByOrNull { it.key }?.value
    }

    private fun median(a: List<Double>): Double? {
        if (a.isEmpty()) return null
        val s = a.sorted(); val n = s.size
        return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2.0
    }

    /** Fork: how the diet factor is named when too few days were logged in Nutrition. */
    const val DIET_MISSING_LABEL = "Diet quality (log meals in Nutrition on 3 of the 7 days)"

    /** Fewer readings than this in the week and a factor falls back to the last 7 days. */
    const val MIN_WEEK_READINGS = 3

    /** The days of [days] in the 7 days ending [today], oldest first. */
    fun lastSevenDays(days: List<DailyMetric>, today: LocalDate): List<DailyMetric> {
        val from = today.minusDays(6).toString(); val to = today.toString()
        return days.filter { it.day in from..to }.sortedBy { it.day }
    }

    /**
     * What one Fitness Age is built from: the inputs, the factors that used the last 7 days because the
     * week had fewer than [MIN_WEEK_READINGS] readings, and the factors with no reading in either, which
     * the screen names instead of leaving out silently.
     */
    data class Built(
        val inputs: VitalityEngine.Inputs,
        val fromLastSevenDays: List<String>,
        val missing: List<String>,
    )

    /** Which days a factor is read from: the week when it has enough readings, else the last 7 days. */
    private fun pick(week: List<DailyMetric>, recent: List<DailyMetric>, has: (DailyMetric) -> Boolean): Pair<List<DailyMetric>, Boolean>? {
        val w = week.count(has)
        if (w >= MIN_WEEK_READINGS) return week to false
        if (recent.count(has) > w) return recent to true
        if (w > 0) return week to false
        return null
    }

    /**
     * The Fitness Age inputs for the week ending [end], each factor from the week or, when the week is thin,
     * from [recent] (the last 7 days). [vo2For] estimates cardio fitness from the days the resting heart
     * rate came from. [regularityByDay] is the Sleep score's regularity by day.
     */
    fun build(
        week: List<DailyMetric>,
        recent: List<DailyMetric>,
        end: LocalDate,
        recentEnd: LocalDate,
        age: Double,
        sex: String,
        bmi: Double?,
        vo2For: (List<DailyMetric>) -> Double?,
        regularityByDay: Map<String, Double>,
        extras: BodyExtras.Values?,
        dietIndex: Double? = null,
    ): Built {
        val fallback = ArrayList<String>(); val missing = ArrayList<String>()
        fun <T> factor(label: String, has: (DailyMetric) -> Boolean, read: (List<DailyMetric>) -> T?): T? {
            val p = pick(week, recent, has)
            if (p == null) { missing.add(label); return null }
            if (p.second) fallback.add(label)
            return read(p.first.filter(has))
        }
        val rhrDays = pick(week, recent) { it.restingHr != null }
        val rhr = factor("Resting heart rate", { it.restingHr != null }) { d -> median(d.map { it.restingHr!!.toDouble() }) }
        val vo2 = rhrDays?.let { vo2For(it.first) }
        if (vo2 == null) missing.add("Cardio fitness") else if (rhrDays.second) fallback.add("Cardio fitness")
        val sleep = factor("Sleep duration", { (it.totalSleepMin ?: 0.0) > 0 }) { d -> d.map { it.totalSleepMin!! / 60.0 }.average() }
        val hrv = factor("Heart-rate variability", { it.avgHrv != null }) { d -> median(d.map { it.avgHrv!! }) }
        val steps = factor("Daily steps", { it.steps != null }) { d -> d.map { it.steps!!.toDouble() }.average() }
        var regularity = regularityAt(regularityByDay, end)
        if (regularity == null) {
            val from = recentEnd.minusDays(6).toString(); val to = recentEnd.toString()
            regularity = regularityByDay.filterKeys { it in from..to }.maxByOrNull { it.key }?.value
            if (regularity == null) missing.add("Sleep regularity") else fallback.add("Sleep regularity")
        }
        // Fork: the week's Nutrition Index. Named when missing so the card says why diet isn't counted.
        if (dietIndex == null) missing.add(DIET_MISSING_LABEL)
        val inputs = VitalityEngine.Inputs(
            chronoAge = age,
            restingHR = rhr,
            sleepHours = sleep,
            sleepRegularity = regularity,
            rmssd = hrv,
            rmssdNorm = VitalityEngine.rmssdNorm(age),
            steps = steps,
            bmi = bmi,
            restingHRIsSleeping = true,
            vo2max = vo2,
            expectedVO2max = FitnessAgeEngine.expectedVO2max(age, sex),
            extras = extras,
            dietIndex = dietIndex,
        )
        return Built(inputs, fallback, missing)
    }

    /** The Fitness Age inputs for one week. [week] is [daysIn] for that week. */
    fun inputs(
        week: List<DailyMetric>,
        age: Double,
        sex: String,
        bmi: Double?,
        vo2max: Double?,
        regularity: Double?,
        extras: BodyExtras.Values?,
    ): VitalityEngine.Inputs {
        val nights = week.mapNotNull { it.totalSleepMin }.map { it / 60.0 }.filter { it > 0 }
        val steps = week.mapNotNull { it.steps }.map { it.toDouble() }
        return VitalityEngine.Inputs(
            chronoAge = age,
            restingHR = median(week.mapNotNull { it.restingHr }.map { it.toDouble() }),
            sleepHours = nights.takeIf { it.isNotEmpty() }?.average(),
            sleepRegularity = regularity,
            rmssd = median(week.mapNotNull { it.avgHrv }),
            rmssdNorm = VitalityEngine.rmssdNorm(age),
            steps = steps.takeIf { it.isNotEmpty() }?.average(),
            bmi = bmi,
            restingHRIsSleeping = true,
            vo2max = vo2max,
            expectedVO2max = FitnessAgeEngine.expectedVO2max(age, sex),
            extras = extras,
        )
    }
}
