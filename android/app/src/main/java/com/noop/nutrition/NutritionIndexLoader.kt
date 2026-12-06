package com.noop.nutrition

import android.content.Context
import com.noop.data.MetricSeriesRow
import com.noop.data.WhoopRepository
import com.noop.ui.ProfileStore
import java.time.LocalDate

/**
 * Fork: reads the 7 days ending on a day and works out the [NutritionIndex]. Every result with a score is also
 * stored as a "nutrition_index" metric row for that end day, so Context-free readers (the stored weekly
 * Fitness Age) can pick it up and a backup keeps it.
 */
object NutritionIndexLoader {

    const val KEY = "nutrition_index"

    suspend fun load(ctx: Context, repo: WhoopRepository, endDay: LocalDate): NutritionIndex.Result {
        val from = endDay.minusDays((NutritionIndex.WINDOW_DAYS - 1).toLong())
        val totals = NutritionStore.dayTotals(ctx, repo, from.toString(), endDay.toString())
        val days = totals.map {
            NutritionIndex.Day(
                day = it.day, kcal = it.kcal, proteinG = it.proteinG, fatG = it.fatG, fiberG = it.fiberG,
                waterMl = it.waterMl, foodCount = it.foodCount, wholeN = it.wholeN, processedN = it.processedN,
            )
        }
        val weight = runCatching {
            val p = ctx.getSharedPreferences(ProfileStore.PREFS, Context.MODE_PRIVATE)
            if (p.contains("weight_kg")) ProfileStore(p).weightKg else 0.0
        }.getOrDefault(0.0)
        val result = NutritionIndex.compute(
            days = days,
            kcalTarget = NutritionStore.target(ctx, NutrientMetric.CALORIES),
            waterTargetMl = NutritionStore.target(ctx, NutrientMetric.WATER),
            weightKg = weight,
        )
        result.index?.let { idx ->
            runCatching { repo.upsertMetricSeries(listOf(MetricSeriesRow(NutritionStore.MIRROR_SOURCE, endDay.toString(), KEY, idx))) }
        }
        return result
    }

    /** The stored index for the 7 days ending [endDay] (or up to 2 days earlier), for readers without a Context. */
    suspend fun stored(repo: WhoopRepository, endDay: LocalDate): Double? = runCatching {
        val earliest = endDay.minusDays(2).toString()
        val rows = repo.metricSeries(NutritionStore.MIRROR_SOURCE, KEY, earliest, endDay.toString()).associate { it.day to it.value }
        NutritionIndex.pickForEnd(rows, endDay.toString(), earliest)
    }.getOrNull()
}
