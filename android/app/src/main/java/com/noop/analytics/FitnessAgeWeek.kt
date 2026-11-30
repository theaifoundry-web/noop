package com.noop.analytics

import com.noop.data.DailyMetric
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/**
 * Fork: Fitness Age is worked out once a week, from the last COMPLETE week (Sunday to Saturday), so it does
 * not jump with one good or bad night. Every factor is a weekly figure: median resting heart rate and HRV,
 * average sleep and steps, the week's cardio-fitness estimate, and the sleep regularity the Sleep score
 * used at the end of that week. The live screen, the coach and the stored weekly value all build their
 * inputs here, so they show one number.
 */
object FitnessAgeWeek {

    /** The Saturday that ends the last complete week before [today]. On a Saturday that is a week ago. */
    fun weekEnd(today: LocalDate): LocalDate =
        today.minusDays(1).with(TemporalAdjusters.previousOrSame(DayOfWeek.SATURDAY))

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
