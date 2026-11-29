package com.noop.nutrition

import android.content.Context
import android.content.SharedPreferences
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject

/**
 * Fasting settings on this phone: the target-length history (so a change from 12 h to 16 h is kept
 * with its date and old days are judged against the target they had), the first-meal time, and the
 * meal plan (generated from those two unless the user edited a slot).
 */
object FastingStore {
    private const val PREFS = "noop_nutrition_prefs"
    private const val K_HISTORY = "fast_target_history"
    private const val K_EAT_START = "fast_eat_start_minute"
    private const val K_SLOTS = "fast_slots"

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun bump() { NutritionStore.changes.value += 1 }

    // ---- target history

    fun history(ctx: Context): List<FastingPlan.TargetChange> = runCatching {
        val arr = JSONArray(prefs(ctx).getString(K_HISTORY, "[]"))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            FastingPlan.TargetChange(o.getString("from"), FastingPlan.clampHours(o.getInt("hours")))
        }.sortedBy { it.fromDay }
    }.getOrDefault(emptyList())

    fun targetToday(ctx: Context): Int = FastingPlan.targetFor(NutritionStore.todayKey(), history(ctx))

    /** Set the fasting target from today on. Rebuilds the meal plan around it. */
    fun setTarget(ctx: Context, hours: Int) {
        val h = FastingPlan.withChange(history(ctx), NutritionStore.todayKey(), hours)
        val arr = JSONArray()
        h.forEach { arr.put(JSONObject().put("from", it.fromDay).put("hours", it.hours)) }
        prefs(ctx).edit().putString(K_HISTORY, arr.toString()).remove(K_SLOTS).apply()
        bump()
    }

    // ---- first meal

    /** Default: an hour after the start of the day set in Nutrition settings (07:00 → 08:00). */
    fun eatStartMinute(ctx: Context): Int =
        prefs(ctx).getInt(K_EAT_START, NutritionStore.paceWindow(ctx).startMinute + 60).coerceIn(4 * 60, 12 * 60)

    fun setEatStartMinute(ctx: Context, minute: Int) {
        prefs(ctx).edit().putInt(K_EAT_START, minute.coerceIn(4 * 60, 12 * 60)).remove(K_SLOTS).apply()
        bump()
    }

    // ---- meal plan

    fun isCustomPlan(ctx: Context): Boolean = prefs(ctx).contains(K_SLOTS)

    fun slots(ctx: Context): List<FastingPlan.Slot> {
        val stored = prefs(ctx).getString(K_SLOTS, null)
        if (stored != null) {
            val parsed = runCatching {
                val arr = JSONArray(stored)
                (0 until arr.length()).map { i ->
                    val o = arr.getJSONObject(i)
                    FastingPlan.Slot(o.getString("id"), o.getString("label"), o.getInt("start"), o.getInt("end"), o.optBoolean("snack"))
                }
            }.getOrNull()
            if (!parsed.isNullOrEmpty()) return FastingPlan.sanitize(parsed)
        }
        return FastingPlan.defaultSlots(eatStartMinute(ctx), targetToday(ctx))
    }

    fun saveSlot(ctx: Context, updated: FastingPlan.Slot) {
        val list = slots(ctx).map { if (it.id == updated.id) updated else it }
        val arr = JSONArray()
        FastingPlan.sanitize(list).forEach {
            arr.put(JSONObject().put("id", it.id).put("label", it.label).put("start", it.startMin).put("end", it.endMin).put("snack", it.snack))
        }
        prefs(ctx).edit().putString(K_SLOTS, arr.toString()).apply()
        bump()
    }

    fun resetPlan(ctx: Context) {
        prefs(ctx).edit().remove(K_SLOTS).apply()
        bump()
    }

    // ---- meals from the food log

    /** Fork: logged food that breaks a fast on [day], with whether it was logged as a snack. */
    suspend fun eatenOn(ctx: Context, day: LocalDate): List<FastingPlan.Eaten> =
        NutritionStore.foodBetween(ctx, day.toString(), day.toString())
            .filter { it.kcal >= FastingPlan.BREAKS_FAST_KCAL }
            .map { FastingPlan.Eaten(it.ts, it.meal == Meal.SNACK) }
            .sortedBy { it.ts }

    /** Epoch seconds of logged food that breaks a fast, from [from] to [to] inclusive. */
    suspend fun mealTimes(ctx: Context, from: LocalDate, to: LocalDate): List<Long> =
        NutritionStore.foodBetween(ctx, from.toString(), to.toString())
            .filter { it.kcal >= FastingPlan.BREAKS_FAST_KCAL }
            .map { it.ts }
            .sorted()
}
