package com.noop.nutrition

/**
 * Nutrition + water tracking (fork feature, Android only).
 *
 * Everything here is local to the phone. Food entries and water entries live in their own small SQLite
 * file ([NutritionDb]) so the main Room schema (and its byte-identical iOS twin) is untouched. Daily totals
 * are ALSO mirrored into the shared metric-series table (see [NutritionStore]) so a `.noopbak` backup keeps
 * the per-day numbers even though it does not carry the individual entries.
 */

/** Which meal an entry belongs to. Stored by [name]. */
enum class Meal(val label: String) {
    BREAKFAST("Breakfast"),
    LUNCH("Lunch"),
    DINNER("Dinner"),
    SNACK("Snack");

    companion object {
        fun fromName(name: String?): Meal {
            val n = name?.trim()?.uppercase().orEmpty()
            return entries.firstOrNull { it.name == n } ?: SNACK
        }

        /** A sensible default meal for a local hour of day. */
        fun forHour(hour: Int): Meal = when (hour) {
            in 4..10 -> BREAKFAST
            in 11..15 -> LUNCH
            in 18..22 -> DINNER
            else -> SNACK
        }
    }
}

/** One logged food item. Macros are grams, energy is kcal. [ts] is unix seconds. */
data class FoodEntry(
    val id: String,
    val ts: Long,
    val day: String,
    val meal: Meal,
    val name: String,
    val portion: String,
    val kcal: Double,
    val proteinG: Double,
    val carbsG: Double,
    val fatG: Double,
    val fiberG: Double,
    /** "high" | "medium" | "low" — how sure the estimate is ("manual" for hand-typed entries). */
    val confidence: String,
    /** "photo" | "coach" | "manual" */
    val source: String,
    val notes: String,
    val updatedTs: Long,
)

/** One logged drink of water. [ts] is unix seconds. */
data class WaterEntry(
    val id: String,
    val ts: Long,
    val day: String,
    val ml: Int,
)

/** The day's sums. */
data class DayTotals(
    val day: String,
    val kcal: Double = 0.0,
    val proteinG: Double = 0.0,
    val carbsG: Double = 0.0,
    val fatG: Double = 0.0,
    val fiberG: Double = 0.0,
    val waterMl: Double = 0.0,
    val foodCount: Int = 0,
    /** Fork: items read as whole foods / ultra-processed ([NutritionIndex.classify]); a mixed item adds 0.5 to each. */
    val wholeN: Double = 0.0,
    val processedN: Double = 0.0,
) {
    fun value(metric: NutrientMetric): Double = when (metric) {
        NutrientMetric.CALORIES -> kcal
        NutrientMetric.PROTEIN -> proteinG
        NutrientMetric.CARBS -> carbsG
        NutrientMetric.FAT -> fatG
        NutrientMetric.FIBER -> fiberG
        NutrientMetric.WATER -> waterMl
    }

    /** True when nothing at all was logged that day (used to keep empty days out of averages). */
    val isEmpty: Boolean get() = foodCount == 0 && kcal <= 0.0 && waterMl <= 0.0
}

/**
 * The tracked metrics. [kind] decides how "meeting the target" is judged:
 *  - [TargetKind.MINIMUM]: more is fine (protein, water) — only being BEHIND is flagged.
 *  - [TargetKind.AIM]: land near it (calories, carbs, fat) — behind is flagged, and finishing well OVER is
 *    flagged too (amber, not red).
 */
enum class NutrientMetric(
    val label: String,
    val unit: String,
    val kind: TargetKind,
    val prefKey: String,
) {
    CALORIES("Calories", "kcal", TargetKind.AIM, "target_kcal"),
    PROTEIN("Protein", "g", TargetKind.MINIMUM, "target_protein"),
    CARBS("Carbs", "g", TargetKind.AIM, "target_carbs"),
    FAT("Fat", "g", TargetKind.AIM, "target_fat"),
    /** Fork: fibre, a floor (more is fine). Default 14 g per 1,000 kcal of the calorie target, at least 25 g. */
    FIBER("Fibre", "g", TargetKind.MINIMUM, "target_fiber"),
    WATER("Water", "ml", TargetKind.MINIMUM, "target_water"),
}

enum class TargetKind { MINIMUM, AIM }
