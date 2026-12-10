package com.noop.nutrition

import android.content.Context
import android.content.SharedPreferences
import com.noop.ai.AiKeyStore
import com.noop.ai.AiProvider
import com.noop.analytics.HydrationStore
import com.noop.data.MetricSeriesRow
import com.noop.data.SecurePrefs
import com.noop.data.WhoopRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/**
 * Read/write seam for food + water entries, targets and the nutrition coach settings.
 *
 * Water entries are ALSO added to the app's existing hydration day total ([HydrationStore]) so the Today
 * hydration card, Health Connect import and backups keep agreeing with this screen. Food day totals are
 * mirrored into metric-series rows under [MIRROR_SOURCE] so a `.noopbak` backup keeps the daily numbers.
 */
object NutritionStore {

    /** Bumped on every write so screens re-read. */
    val changes = MutableStateFlow(0)

    const val MIRROR_SOURCE = "nutrition-log"
    private const val PREFS = "noop_nutrition_prefs"
    private const val SECURE_FILE = "noop_nutrition_secure"
    private const val KEY_ANTHROPIC = "anthropic_key"

    /** Sane caps so a stray digit can't bank absurd numbers. */
    const val MAX_WATER_ML = 3000
    const val MAX_KCAL = 5000.0
    const val MAX_GRAMS = 500.0

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun db(ctx: Context) = NutritionDb.get(ctx)

    // ---------------------------------------------------------------- day keys

    fun zone(): ZoneId = ZoneId.systemDefault()

    /** Local yyyy-MM-dd for a unix-seconds timestamp. */
    fun dayKey(ts: Long): String = Instant.ofEpochSecond(ts).atZone(zone()).toLocalDate().toString()

    fun todayKey(): String = LocalDate.now(zone()).toString()

    fun daysBetween(from: LocalDate, to: LocalDate): List<String> {
        if (to.isBefore(from)) return emptyList()
        val out = ArrayList<String>()
        var d = from
        while (!d.isAfter(to)) { out += d.toString(); d = d.plusDays(1) }
        return out
    }

    private fun nowSec() = System.currentTimeMillis() / 1000L

    // ---------------------------------------------------------------- targets + settings

    /** Default targets: 0 = "not set" except water, which has a sensible starting goal. */
    private fun defaultTarget(m: NutrientMetric): Double = when (m) {
        NutrientMetric.WATER -> 3000.0
        NutrientMetric.CALORIES -> 2200.0
        NutrientMetric.PROTEIN -> 120.0
        else -> 0.0
    }

    fun target(ctx: Context, m: NutrientMetric): Double {
        if (m == NutrientMetric.FIBER && !prefs(ctx).contains(m.prefKey)) {
            // IOM adequate intake: 14 g per 1,000 kcal; never below 25 g.
            return kotlin.math.max(25.0, kotlin.math.round(target(ctx, NutrientMetric.CALORIES) * 14.0 / 1000.0))
        }
        return prefs(ctx).getFloat(m.prefKey, defaultTarget(m).toFloat()).toDouble().coerceAtLeast(0.0)
    }

    fun setTarget(ctx: Context, m: NutrientMetric, value: Double) {
        prefs(ctx).edit().putFloat(m.prefKey, value.coerceIn(0.0, if (m == NutrientMetric.WATER) 10000.0 else 10000.0).toFloat()).apply()
        changes.value += 1
    }

    fun paceWindow(ctx: Context): NutritionPace.Window = NutritionPace.Window(
        prefs(ctx).getInt("wake_minute", 7 * 60),
        prefs(ctx).getInt("sleep_minute", 22 * 60),
    ).sane()

    fun setPaceWindow(ctx: Context, startMinute: Int, endMinute: Int) {
        prefs(ctx).edit().putInt("wake_minute", startMinute).putInt("sleep_minute", endMinute).apply()
        changes.value += 1
    }

    /** Usual bedtime (minutes after midnight, may be ≥1440 for after-midnight) when no sleep data exists. */
    fun usualBedMinute(ctx: Context): Int = prefs(ctx).getInt("usual_bed_minute", 23 * 60)
    fun setUsualBedMinute(ctx: Context, m: Int) { prefs(ctx).edit().putInt("usual_bed_minute", m).apply(); changes.value += 1 }

    fun metabolism(ctx: Context): CaffeineWindow.Metabolism =
        CaffeineWindow.Metabolism.fromName(prefs(ctx).getString("caffeine_metabolism", null))
    fun setMetabolism(ctx: Context, m: CaffeineWindow.Metabolism) {
        prefs(ctx).edit().putString("caffeine_metabolism", m.name).apply(); changes.value += 1
    }

    fun coachModel(ctx: Context): String = prefs(ctx).getString("coach_model", null)?.takeIf { it.isNotBlank() }
        ?: NutritionCoach.DEFAULT_MODEL
    fun setCoachModel(ctx: Context, model: String) { prefs(ctx).edit().putString("coach_model", model.trim()).apply() }

    /** Caffeine drink labels, keyed by caffeine intake id (the shared intake log only stores time + mg). */
    fun caffeineLabel(ctx: Context, id: String): String? = prefs(ctx).getString("caf_label_$id", null)
    fun setCaffeineLabel(ctx: Context, id: String, label: String) {
        prefs(ctx).edit().putString("caf_label_$id", label.take(40)).apply()
    }

    // ---------------------------------------------------------------- API key (encrypted)

    /** The Anthropic key for the food coach: its own saved key, else an Anthropic key saved in AI Coach. */
    fun anthropicKey(ctx: Context): String? =
        runCatching { SecurePrefs.of(ctx, SECURE_FILE).getString(KEY_ANTHROPIC, null) }.getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: runCatching { AiKeyStore.read(ctx, AiProvider.ANTHROPIC) }.getOrNull()
                ?.takeIf { AiKeyStore.keyOwner(ctx) == AiProvider.ANTHROPIC }

    fun hasOwnKey(ctx: Context): Boolean =
        runCatching { SecurePrefs.of(ctx, SECURE_FILE).getString(KEY_ANTHROPIC, null) }.getOrNull()?.isNotBlank() == true

    fun saveAnthropicKey(ctx: Context, key: String) {
        val k = key.trim()
        val p = SecurePrefs.of(ctx, SECURE_FILE).edit()
        if (k.isEmpty()) p.remove(KEY_ANTHROPIC) else p.putString(KEY_ANTHROPIC, k)
        p.apply()
        changes.value += 1
    }

    // ---------------------------------------------------------------- food

    data class FoodDraft(
        val name: String,
        val portion: String = "",
        val kcal: Double = 0.0,
        val proteinG: Double = 0.0,
        val carbsG: Double = 0.0,
        val fatG: Double = 0.0,
        val fiberG: Double = 0.0,
        val meal: Meal? = null,
        val ts: Long? = null,
        val confidence: String = "",
        val source: String = "manual",
        val notes: String = "",
    )

    private fun clampG(v: Double) = if (v.isFinite()) v.coerceIn(0.0, MAX_GRAMS) else 0.0
    private fun clampK(v: Double) = if (v.isFinite()) v.coerceIn(0.0, MAX_KCAL) else 0.0

    /** Never in the future (a typo'd time can't land food on tomorrow). */
    private fun sanitizeTs(ts: Long?): Long { val now = nowSec(); return (ts ?: now).coerceIn(now - 400L * 86_400L, now) }

    suspend fun addFood(ctx: Context, repo: WhoopRepository, d: FoodDraft): FoodEntry = withContext(Dispatchers.IO + NonCancellable) {
        val ts = sanitizeTs(d.ts)
        val hour = Instant.ofEpochSecond(ts).atZone(zone()).hour
        val e = FoodEntry(
            id = UUID.randomUUID().toString(), ts = ts, day = dayKey(ts),
            meal = d.meal ?: Meal.forHour(hour), name = d.name.trim().ifEmpty { "Food" }.take(80),
            portion = d.portion.trim().take(80), kcal = clampK(d.kcal), proteinG = clampG(d.proteinG),
            carbsG = clampG(d.carbsG), fatG = clampG(d.fatG), fiberG = clampG(d.fiberG),
            confidence = d.confidence.take(12), source = d.source.take(12), notes = d.notes.take(300), updatedTs = nowSec(),
        )
        db(ctx).upsertFood(e)
        mirrorFoodDay(ctx, repo, e.day)
        changes.value += 1
        e
    }

    /** Replace an entry's fields (moving it to another day if its time changed). Null when the id is gone. */
    suspend fun updateFood(ctx: Context, repo: WhoopRepository, updated: FoodEntry): FoodEntry? = withContext(Dispatchers.IO + NonCancellable) {
        val old = db(ctx).food(updated.id) ?: return@withContext null
        val ts = sanitizeTs(updated.ts)
        val e = updated.copy(
            ts = ts, day = dayKey(ts), name = updated.name.trim().ifEmpty { old.name }.take(80),
            portion = updated.portion.trim().take(80), kcal = clampK(updated.kcal), proteinG = clampG(updated.proteinG),
            carbsG = clampG(updated.carbsG), fatG = clampG(updated.fatG), fiberG = clampG(updated.fiberG),
            updatedTs = nowSec(),
        )
        db(ctx).upsertFood(e)
        mirrorFoodDay(ctx, repo, e.day)
        if (old.day != e.day) mirrorFoodDay(ctx, repo, old.day)
        changes.value += 1
        e
    }

    /** Delete and return the removed entry (so the UI can offer Undo via [restoreFood]). */
    suspend fun deleteFood(ctx: Context, repo: WhoopRepository, id: String): FoodEntry? = withContext(Dispatchers.IO + NonCancellable) {
        val old = db(ctx).food(id) ?: return@withContext null
        db(ctx).deleteFood(id)
        mirrorFoodDay(ctx, repo, old.day)
        changes.value += 1
        old
    }

    suspend fun restoreFood(ctx: Context, repo: WhoopRepository, e: FoodEntry) = withContext(Dispatchers.IO + NonCancellable) {
        db(ctx).upsertFood(e)
        mirrorFoodDay(ctx, repo, e.day)
        changes.value += 1
    }

    suspend fun food(ctx: Context, id: String): FoodEntry? = withContext(Dispatchers.IO + NonCancellable) { db(ctx).food(id) }

    suspend fun foodBetween(ctx: Context, fromDay: String, toDay: String): List<FoodEntry> =
        withContext(Dispatchers.IO + NonCancellable) { db(ctx).foodBetween(fromDay, toDay) }

    private suspend fun mirrorFoodDay(ctx: Context, repo: WhoopRepository, day: String) {
        val rows = db(ctx).foodBetween(day, day)
        val t = sumFood(day, rows)
        runCatching {
            repo.upsertMetricSeries(
                listOf(
                    MetricSeriesRow(MIRROR_SOURCE, day, "calories_in", t.kcal),
                    MetricSeriesRow(MIRROR_SOURCE, day, "protein_g", t.proteinG),
                    MetricSeriesRow(MIRROR_SOURCE, day, "carbs_g", t.carbsG),
                    MetricSeriesRow(MIRROR_SOURCE, day, "fat_g", t.fatG),
                    MetricSeriesRow(MIRROR_SOURCE, day, "fiber_g", t.fiberG),
                    MetricSeriesRow(MIRROR_SOURCE, day, "food_count", t.foodCount.toDouble()),
                    MetricSeriesRow(MIRROR_SOURCE, day, "food_whole_n", t.wholeN),
                    MetricSeriesRow(MIRROR_SOURCE, day, "food_processed_n", t.processedN),
                ),
            )
        }
    }

    fun sumFood(day: String, rows: List<FoodEntry>) = DayTotals(
        day = day,
        kcal = rows.sumOf { it.kcal }, proteinG = rows.sumOf { it.proteinG }, carbsG = rows.sumOf { it.carbsG },
        fatG = rows.sumOf { it.fatG }, fiberG = rows.sumOf { it.fiberG }, foodCount = rows.size,
        wholeN = rows.sumOf { NutritionIndex.classify(it.name).first },
        processedN = rows.sumOf { NutritionIndex.classify(it.name).second },
    )

    // ---------------------------------------------------------------- water

    suspend fun addWater(ctx: Context, repo: WhoopRepository, ml: Int, ts: Long? = null): WaterEntry? = withContext(Dispatchers.IO + NonCancellable) {
        if (ml <= 0) return@withContext null
        val amount = ml.coerceAtMost(MAX_WATER_ML)
        val t = sanitizeTs(ts)
        val e = WaterEntry(UUID.randomUUID().toString(), t, dayKey(t), amount)
        db(ctx).insertWater(e)
        runCatching { HydrationStore.log(repo, amount, t) }
        changes.value += 1
        e
    }

    suspend fun deleteWater(ctx: Context, repo: WhoopRepository, id: String): WaterEntry? = withContext(Dispatchers.IO + NonCancellable) {
        val old = db(ctx).water(id) ?: return@withContext null
        db(ctx).deleteWater(id)
        runCatching { HydrationStore.remove(repo, old.ml, old.ts) }
        changes.value += 1
        old
    }

    suspend fun restoreWater(ctx: Context, repo: WhoopRepository, e: WaterEntry) = withContext(Dispatchers.IO + NonCancellable) {
        db(ctx).insertWater(e)
        runCatching { HydrationStore.log(repo, e.ml, e.ts) }
        changes.value += 1
    }

    suspend fun waterBetween(ctx: Context, fromDay: String, toDay: String): List<WaterEntry> =
        withContext(Dispatchers.IO + NonCancellable) { db(ctx).waterBetween(fromDay, toDay) }

    // ---------------------------------------------------------------- totals

    /**
     * Per-day totals for every day in [fromDay]..[toDay] (inclusive, empty days included).
     * Water = the app-wide hydration total (this screen's entries + older taps + Health Connect imports).
     * Food = this screen's entries; for a day with none (e.g. after restoring a backup), the mirrored
     * metric-series totals are used instead.
     */
    suspend fun dayTotals(ctx: Context, repo: WhoopRepository, fromDay: String, toDay: String): List<DayTotals> =
        withContext(Dispatchers.IO + NonCancellable) {
            val days = daysBetween(LocalDate.parse(fromDay), LocalDate.parse(toDay))
            val food = db(ctx).foodBetween(fromDay, toDay).groupBy { it.day }
            val waterRows = runCatching {
                repo.metricSeries(HydrationStore.SOURCE_ID, HydrationStore.KEY, fromDay, toDay) +
                    repo.metricSeries(HydrationStore.SOURCE_ID, HydrationStore.KEY_IMPORTED, fromDay, toDay)
            }.getOrDefault(emptyList())
            val water = HydrationStore.sumByDay(waterRows)
            val mirror: Map<String, Map<String, Double>> = runCatching {
                listOf("calories_in", "protein_g", "carbs_g", "fat_g", "fiber_g", "food_count", "food_whole_n", "food_processed_n").flatMap { k ->
                    repo.metricSeries(MIRROR_SOURCE, k, fromDay, toDay)
                }.groupBy { it.day }.mapValues { (_, rs) -> rs.associate { it.key to it.value } }
            }.getOrDefault(emptyMap())
            days.map { d ->
                val entries = food[d]
                val base = if (!entries.isNullOrEmpty()) sumFood(d, entries) else {
                    val m = mirror[d]
                    if (m == null) DayTotals(d) else DayTotals(
                        day = d, kcal = m["calories_in"] ?: 0.0, proteinG = m["protein_g"] ?: 0.0,
                        carbsG = m["carbs_g"] ?: 0.0, fatG = m["fat_g"] ?: 0.0, fiberG = m["fiber_g"] ?: 0.0,
                        foodCount = (m["food_count"] ?: 0.0).toInt(),
                        wholeN = m["food_whole_n"] ?: 0.0, processedN = m["food_processed_n"] ?: 0.0,
                    )
                }
                base.copy(waterMl = water[d] ?: 0.0)
            }
        }
}
