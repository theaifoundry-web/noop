package com.noop.nutrition

import android.content.Context
import com.noop.analytics.CaffeineIntake
import com.noop.ui.addCaffeineIntake
import com.noop.ui.loadCaffeineIntakes
import com.noop.ui.removeCaffeineIntake

/**
 * One shared caffeine log. The Caffeine Window, the food coach and the existing Insights caffeine card all
 * read and write the SAME stored intake list (time + mg), so a drink logged in one place shows up in the
 * others and nothing is counted twice. Drink names are kept on the side ([NutritionStore.caffeineLabel])
 * because the shared format only carries time + mg.
 */
object CaffeineLogBridge {

    @Synchronized
    fun add(ctx: Context, atEpochSec: Long, mg: Double?, label: String): String {
        val now = System.currentTimeMillis() / 1000L
        val at = atEpochSec.coerceIn(now - 36 * 3600L, now) // inside the log's 48 h retention, never future
        val before = loadCaffeineIntakes(ctx).map { it.id }.toSet()
        val after = addCaffeineIntake(ctx, at, mg?.let { String.format(java.util.Locale.US, "%.0f", it) })
        val id = after.firstOrNull { it.id !in before }?.id ?: return ""
        NutritionStore.setCaffeineLabel(ctx, id, label)
        NutritionStore.changes.value += 1
        return id
    }

    @Synchronized
    fun remove(ctx: Context, id: String) {
        removeCaffeineIntake(ctx, id)
        NutritionStore.changes.value += 1
    }

    fun all(ctx: Context): List<CaffeineIntake> = loadCaffeineIntakes(ctx)

    fun label(ctx: Context, intake: CaffeineIntake): String =
        NutritionStore.caffeineLabel(ctx, intake.id) ?: "Caffeine"
}
