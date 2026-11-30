package com.noop.analytics

import com.noop.data.MetricSeriesRow
import com.noop.data.WhoopRepository
import java.util.concurrent.ConcurrentHashMap

/**
 * Fork: the per-night inputs to the Rest score that are NOT on the DailyMetric row (timing consistency,
 * personal sleep need, wind-down credit). Many screens recompute Rest from a DailyMetric with
 * [RestScorer.restFromDaily]; this lets every one of them land on the same number the engine stored.
 *
 * Filled by IntelligenceEngine on every scoring pass and persisted to metricSeries (keys below, computed
 * "-noop" id), and preloaded from there at app start so the first screen after launch is consistent too.
 */
object RestInputs {
    data class Inputs(val consistency: Double?, val needHours: Double?, val windDown: Double?, val preSleepHr: Double?)

    const val KEY_CONSISTENCY = "rest_in_consistency"
    const val KEY_NEED = "rest_in_need_h"
    const val KEY_WIND_DOWN = "rest_in_wind_down"
    const val KEY_PRE_SLEEP_HR = "pre_sleep_hr"

    private val byDay = ConcurrentHashMap<String, Inputs>()

    fun get(day: String): Inputs? = byDay[day]

    fun put(day: String, inputs: Inputs) { byDay[day] = inputs }

    fun rows(computedId: String, day: String, i: Inputs): List<MetricSeriesRow> = buildList {
        i.consistency?.let { add(MetricSeriesRow(deviceId = computedId, day = day, key = KEY_CONSISTENCY, value = it)) }
        i.needHours?.let { add(MetricSeriesRow(deviceId = computedId, day = day, key = KEY_NEED, value = it)) }
        i.windDown?.let { add(MetricSeriesRow(deviceId = computedId, day = day, key = KEY_WIND_DOWN, value = it)) }
        i.preSleepHr?.let { add(MetricSeriesRow(deviceId = computedId, day = day, key = KEY_PRE_SLEEP_HR, value = it)) }
    }

    suspend fun preload(repo: WhoopRepository, activeStrapId: String, from: String, to: String) {
        val cons = repo.metricSeriesComputedUnion(activeStrapId, KEY_CONSISTENCY, from, to).associate { it.day to it.value }
        val need = repo.metricSeriesComputedUnion(activeStrapId, KEY_NEED, from, to).associate { it.day to it.value }
        val wind = repo.metricSeriesComputedUnion(activeStrapId, KEY_WIND_DOWN, from, to).associate { it.day to it.value }
        val pre = repo.metricSeriesComputedUnion(activeStrapId, KEY_PRE_SLEEP_HR, from, to).associate { it.day to it.value }
        (cons.keys + need.keys + wind.keys + pre.keys).forEach { d ->
            byDay.putIfAbsent(d, Inputs(cons[d], need[d], wind[d], pre[d]))
        }
    }
}
