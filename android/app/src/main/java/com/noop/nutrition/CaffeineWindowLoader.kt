package com.noop.nutrition

import android.content.Context
import com.noop.data.WhoopRepository
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Feeds [CaffeineWindow] with real sleep data: today's wake time (end of the most recent main sleep),
 * a typical bedtime (median onset of the last two weeks of main sleeps) and last night's sleep quality.
 * Falls back to the user's usual times from settings when there's no sleep data.
 */
object CaffeineWindowLoader {

    data class Loaded(
        val plan: CaffeineWindow.Plan,
        val wakeFromSleepData: Boolean,
        val bedFromSleepData: Boolean,
        val lastSleepHours: Double?,
        val intakes: List<com.noop.analytics.CaffeineIntake>,
    )

    private const val MAIN_SLEEP_MIN_SEC = 3 * 3600L

    suspend fun load(ctx: Context, repo: WhoopRepository, deviceId: String, recovery: Double?): Loaded = withContext(Dispatchers.IO) {
        val zone = NutritionStore.zone()
        val now = System.currentTimeMillis() / 1000L
        val sessions = runCatching { repo.allSleepSessionsUnion(deviceId, days = 21) }.getOrDefault(emptyList())
            .filter { it.endTs - it.effectiveStartTs >= MAIN_SLEEP_MIN_SEC && it.endTs <= now + 600 }
            .sortedBy { it.endTs }

        // Wake: the latest main sleep that ended in the last 20 h (so last night counts until this evening).
        val last = sessions.lastOrNull()
        val wakeFromData = last != null && now - last.endTs in 0..(20 * 3600L)
        val todayMidnight = LocalDate.now(zone).atStartOfDay(zone).toEpochSecond()
        val wake = if (wakeFromData) last!!.endTs else {
            val usualWake = NutritionStore.paceWindow(ctx).startMinute
            todayMidnight + usualWake * 60L
        }

        // Bedtime: median onset of recent main sleeps, placed on the evening after [wake].
        val onsets = sessions.takeLast(14).map {
            val lt = Instant.ofEpochSecond(it.effectiveStartTs).atZone(zone).toLocalTime()
            lt.hour * 60 + lt.minute
        }
        val typical = CaffeineWindow.typicalBedMinute(onsets)
        val bedMinute = typical ?: NutritionStore.usualBedMinute(ctx).let { if (it < 12 * 60) it + 1440 else it }
        val wakeDayMidnight = Instant.ofEpochSecond(wake).atZone(zone).toLocalDate().atStartOfDay(zone).toEpochSecond()
        var bed = wakeDayMidnight + bedMinute * 60L
        // Night shifts: bedtime must fall 8–20 h after waking; otherwise use the nearest such evening.
        while (bed - wake < 8 * 3600L) bed += 86_400L
        while (bed - wake > 22 * 3600L) bed -= 86_400L
        if (bed - wake < 4 * 3600L) bed = wake + 16 * 3600L

        val lastHours = if (wakeFromData) (last!!.endTs - last.effectiveStartTs) / 3600.0 else null
        val adjustment = if (wakeFromData) CaffeineWindow.adjustmentFor(lastHours, last!!.efficiency, recovery)
        else CaffeineWindow.SleepAdjustment.UNKNOWN

        val intakes = CaffeineLogBridge.all(ctx)
        val plan = CaffeineWindow.plan(
            CaffeineWindow.Inputs(
                nowEpochSec = now,
                wakeEpochSec = wake,
                bedEpochSec = bed,
                intakes = intakes.map { CaffeineWindow.Intake(it.atEpochSec, it.mg) },
                metabolism = CaffeineWindow.Metabolism.TYPICAL,
                adjustment = adjustment,
            ),
        )
        Loaded(plan, wakeFromData, typical != null, lastHours, intakes)
    }
}
