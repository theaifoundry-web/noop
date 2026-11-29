package com.noop.ui

import com.noop.analytics.BodyExtras
import com.noop.analytics.BodyExtrasLoader
import com.noop.analytics.FitnessAgeEngine
import com.noop.analytics.IntelligenceEngine
import com.noop.analytics.VitalityEngine
import com.noop.data.DailyMetric
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Fork: ONE Fitness Age for the whole app. It is the mortality-hazard Body Age (VitalityEngine) worked out
 * live from the last 7 days, the profile, the smart-scale report and the blood test, so Today, Health and
 * the detail screen always show the same number and a new upload counts straight away.
 * The old VO₂max-only age (FitnessAgeEngine) is now just one input: the "Cardio fitness" factor.
 */
internal object FitnessAgeLive {
    data class State(
        val result: VitalityEngine.Result?,
        val contributions: List<VitalityEngine.Contribution>,
        val extras: BodyExtras.Values?,
        val vo2max: Double?,
        val expectedVo2max: Double?,
    )

    private fun median(a: List<Double>): Double? {
        if (a.isEmpty()) return null
        val s = a.sorted(); val n = s.size
        return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2.0
    }

    /** Same inputs and aggregation as the weekly IntelligenceEngine write (median HR/HRV, mean sleep/steps). */
    fun inputs(days: List<DailyMetric>, profile: ProfileStore, extras: BodyExtras.Values?): VitalityEngine.Inputs {
        val last7 = days.takeLast(7)
        val nights = last7.mapNotNull { it.totalSleepMin }.map { it / 60.0 }.filter { it > 0 }
        val hrvs = last7.mapNotNull { it.avgHrv }
        val rhrs = last7.mapNotNull { it.restingHr }.map { it.toDouble() }
        val steps = last7.mapNotNull { it.steps }.map { it.toDouble() }
        val age = profile.age.toDouble()
        return VitalityEngine.Inputs(
            chronoAge = age, restingHR = median(rhrs), sleepHours = nights.takeIf { it.isNotEmpty() }?.average(),
            sleepConsistency = VitalityEngine.sleepConsistency(nights),
            rmssd = median(hrvs), rmssdNorm = VitalityEngine.rmssdNorm(age),
            steps = steps.takeIf { it.isNotEmpty() }?.average(),
            bmi = VitalityEngine.bmiOrNull(profile.weightKg, profile.heightCm),
            restingHRIsSleeping = true,
            vo2max = runCatching { IntelligenceEngine.weeklyVo2max(last7, profile.toUserProfile()) }.getOrNull(),
            expectedVO2max = FitnessAgeEngine.expectedVO2max(age, profile.sex),
            extras = extras,
        )
    }

    suspend fun load(vm: AppViewModel, days: List<DailyMetric>, profile: ProfileStore): State = withContext(Dispatchers.Default) {
        val extras = runCatching {
            BodyExtrasLoader.load(vm.repo, System.currentTimeMillis() / 1000L, profile.heightCm, profile.sex, profile.age.toDouble())
        }.getOrNull()
        val inp = inputs(days, profile, extras)
        State(
            result = if (profile.age > 0) VitalityEngine.compute(inp) else null,
            contributions = VitalityEngine.contributions(inp),
            extras = extras,
            vo2max = inp.vo2max,
            expectedVo2max = inp.expectedVO2max,
        )
    }
}
