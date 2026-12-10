package com.noop.ui

import com.noop.analytics.BodyExtras
import com.noop.analytics.BodyExtrasLoader
import com.noop.analytics.FitnessAgeWeek
import com.noop.analytics.IntelligenceEngine
import com.noop.analytics.RestInputs
import com.noop.analytics.VitalityEngine
import com.noop.data.DailyMetric
import com.noop.data.WhoopRepository
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Fork: ONE Fitness Age for the whole app: the mortality-hazard Body Age (VitalityEngine) for the last
 * 7 complete days (see [FitnessAgeWeek]), so Today, Health, the coach and the stored daily value always show
 * the same number. It updates every morning on that rolling window. Inputs are the week's band data
 * (a factor with fewer than three readings that week uses the last 7 days, and one with none is named as
 * missing),
 * the profile, the smart-scale report as of the week's end, and the Sleep score's own regularity. The
 * blood test is not part of it.
 */
internal object FitnessAgeLive {
    data class State(
        val result: VitalityEngine.Result?,
        val contributions: List<VitalityEngine.Contribution>,
        val extras: BodyExtras.Values?,
        val vo2max: Double?,
        val expectedVo2max: Double?,
        /** The last day (yesterday) of the 7 days this Fitness Age is for. */
        val weekEnd: LocalDate,
        /** Factors read from the last 7 days because that week had too few readings. */
        val fromLastSevenDays: List<String> = emptyList(),
        /** Factors with no reading in that week or the last 7 days, named on screen rather than dropped. */
        val missing: List<String> = emptyList(),
    )

    suspend fun load(vm: AppViewModel, days: List<DailyMetric>, profile: ProfileStore): State =
        load(vm.repo, vm.activeStrapId, days, profile, vm.getApplication())

    /** [ctx] reads the week's Nutrition Index; without one the stored index for that week is used. */
    suspend fun load(
        repo: WhoopRepository, activeStrapId: String, days: List<DailyMetric>, profile: ProfileStore,
        ctx: android.content.Context? = null,
    ): State =
        withContext(Dispatchers.Default) {
            val zone = ZoneId.systemDefault()
            val today = LocalDate.now(zone)
            val end = FitnessAgeWeek.weekEnd(today)
            val endSec = end.plusDays(1).atStartOfDay(zone).toEpochSecond() - 1
            val age = profile.age.toDouble()
            val extras = runCatching { BodyExtrasLoader.load(repo, endSec, profile.heightCm, profile.sex, age) }.getOrNull()
            val regularityByDay = runCatching {
                repo.metricSeriesComputedUnion(activeStrapId, RestInputs.KEY_CONSISTENCY,
                    FitnessAgeWeek.weekStart(end).toString(), today.toString()).associate { it.day to it.value }
            }.getOrDefault(emptyMap())
            val diet = if (ctx != null) {
                runCatching { com.noop.nutrition.NutritionIndexLoader.load(ctx, repo, end).index }.getOrNull()
            } else com.noop.nutrition.NutritionIndexLoader.stored(repo, end)
            val built = FitnessAgeWeek.build(
                week = FitnessAgeWeek.daysIn(days, end),
                recent = FitnessAgeWeek.lastSevenDays(days, today),
                end = end, recentEnd = today, age = age, sex = profile.sex,
                bmi = VitalityEngine.bmiOrNull(profile.weightKg, profile.heightCm),
                vo2For = { d -> runCatching { IntelligenceEngine.weeklyVo2max(d, profile.toUserProfile()) }.getOrNull() },
                regularityByDay = regularityByDay, extras = extras, dietIndex = diet,
            )
            val inp = built.inputs
            State(
                result = if (profile.age > 0) VitalityEngine.compute(inp) else null,
                contributions = VitalityEngine.contributions(inp),
                extras = extras,
                vo2max = inp.vo2max,
                expectedVo2max = inp.expectedVO2max,
                weekEnd = end,
                fromLastSevenDays = built.fromLastSevenDays,
                missing = built.missing,
            )
        }
}
