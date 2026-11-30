package com.noop.analytics

import android.content.Context
import com.noop.data.WhoopRepository
import com.noop.nutrition.NutrientMetric
import com.noop.nutrition.NutritionStore
import com.noop.ui.ProfileStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/**
 * Fork: keeps one [WeeklyReport] per finished week (Monday–Sunday) in a small file on the phone, makes the
 * missing ones (up to 12 weeks back) whenever the app opens, and builds a live "this week so far" view.
 */
object WeeklyReportStore {
    private const val FILE = "weekly_reports.json"
    private val lock = Mutex()

    private fun file(ctx: Context) = File(ctx.filesDir, FILE)

    fun all(ctx: Context): List<WeeklyReport> = runCatching {
        val f = file(ctx)
        if (!f.exists()) return emptyList()
        val arr = JSONArray(f.readText())
        (0 until arr.length()).mapNotNull { fromJson(arr.optJSONObject(it)) }.sortedByDescending { it.weekStart }
    }.getOrDefault(emptyList())

    fun latest(ctx: Context): WeeklyReport? = all(ctx).firstOrNull()

    private fun saveAll(ctx: Context, reports: List<WeeklyReport>) {
        val arr = JSONArray()
        reports.sortedByDescending { it.weekStart }.take(104).forEach { arr.put(toJson(it)) }
        runCatching {
            val tmp = File(ctx.filesDir, "$FILE.tmp")
            tmp.writeText(arr.toString())
            tmp.renameTo(file(ctx))
        }
    }

    fun mondayOf(d: LocalDate): LocalDate = d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

    /** Generate any finished week that has data but no report yet. Returns how many were added. */
    suspend fun generateMissing(ctx: Context, repo: WhoopRepository, activeStrapId: String): Int = withContext(Dispatchers.IO) {
        lock.withLock {
            val have = all(ctx)
            val haveKeys = have.map { it.weekStart }.toSet()
            val zone = ZoneId.systemDefault()
            val thisMonday = mondayOf(LocalDate.now(zone))
            val days = runCatching { repo.daysMerged(activeStrapId) }.getOrDefault(emptyList())
            if (days.isEmpty()) return@withLock 0
            val firstDay = runCatching { LocalDate.parse(days.first().day) }.getOrNull() ?: return@withLock 0
            val added = ArrayList<WeeklyReport>()
            for (w in 1..12) {
                val start = thisMonday.minusWeeks(w.toLong())
                if (start.plusDays(6).isBefore(firstDay)) break
                if (start.toString() in haveKeys) continue
                val r = runCatching { buildFor(ctx, repo, activeStrapId, start, days) }.getOrNull() ?: continue
                if (r.daysWithData >= 3) added += r
            }
            if (added.isNotEmpty()) saveAll(ctx, have + added)
            added.size
        }
    }

    /** The report for the week starting [monday]; for the current week it covers Monday to today. */
    suspend fun buildFor(
        ctx: Context, repo: WhoopRepository, activeStrapId: String, monday: LocalDate,
        preloadedDays: List<com.noop.data.DailyMetric>? = null,
    ): WeeklyReport = withContext(Dispatchers.IO) {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val end = minOf(monday.plusDays(6), today)
        val prevStart = monday.minusWeeks(1)
        val all = preloadedDays ?: runCatching { repo.daysMerged(activeStrapId) }.getOrDefault(emptyList())
        val byDay = all.associateBy { it.day }
        val totals = runCatching { NutritionStore.dayTotals(ctx, repo, prevStart.toString(), end.toString()) }.getOrDefault(emptyList()).associateBy { it.day }

        fun row(d: LocalDate): WeeklyReportBuilder.Day {
            val k = d.toString()
            val m = byDay[k]
            val inputs = RestInputs.get(k)
            val t = totals[k]
            return WeeklyReportBuilder.Day(
                day = k,
                recovery = m?.recovery,
                sleepScore = m?.let { runCatching { RestScorer.restFromDaily(it) }.getOrNull() },
                sleepHours = m?.totalSleepMin?.let { it / 60.0 }?.takeIf { it > 0 },
                consistency = inputs?.consistency,
                windDown = inputs?.windDown,
                restingHr = m?.restingHr?.toDouble(),
                hrv = m?.avgHrv,
                strain = m?.strain,
                steps = m?.steps?.toDouble()?.takeIf { it > 0 },
                kcal = t?.kcal?.takeIf { it > 0 },
                proteinG = t?.proteinG,
                waterMl = t?.waterMl,
            )
        }
        val thisWeek = generateSequence(monday) { it.plusDays(1) }.takeWhile { !it.isAfter(end) }.map { row(it) }.toList()
        val lastWeek = generateSequence(prevStart) { it.plusDays(1) }.take(7).map { row(it) }.toList()

        val need = thisWeek.mapNotNull { RestInputs.get(it.day)?.needHours }.takeIf { it.isNotEmpty() }?.average() ?: 8.0
        val targets = WeeklyReportBuilder.Targets(
            waterMl = NutritionStore.target(ctx, NutrientMetric.WATER),
            proteinG = NutritionStore.target(ctx, NutrientMetric.PROTEIN),
            kcal = NutritionStore.target(ctx, NutrientMetric.CALORIES),
            sleepNeedHours = need,
        )
        // Body: scale readings this week, the stand-up test average, latest Body Age.
        val startSec = monday.atStartOfDay(zone).toEpochSecond()
        val endSec = end.plusDays(1).atStartOfDay(zone).toEpochSecond()
        val lab = runCatching { BodyExtrasLoader.labRows(repo) }.getOrDefault(emptyList())
        fun firstLast(key: String): Pair<Double?, Double?> {
            val all2 = lab.filter { it.markerKey == key && it.value != null }.sortedBy { it.takenAt }
            val inWeek = all2.filter { it.takenAt in startSec until endSec }
            if (inWeek.isEmpty()) return null to null
            val before = all2.lastOrNull { it.takenAt < startSec }?.value ?: inWeek.first().value
            return before to inWeek.last().value
        }
        val (w0, w1) = firstLast("weight")
        val (bf0, bf1) = firstLast("body_fat")
        val uploads = lab.filter { it.source.startsWith("ai-scale") && it.takenAt in startSec until endSec }.map { it.source }.toSet().size
        val stand = runCatching { repo.labMarkersByKey(BodyExtrasLoader.LAB_DEVICE_ID, "ortho_hr_rise") }.getOrDefault(emptyList())
            .filter { it.takenAt in startSec until endSec }.mapNotNull { it.value }.takeIf { it.isNotEmpty() }?.average()
        val bodyAge = runCatching { repo.latestMetricComputedUnion(activeStrapId, "body_age")?.value }.getOrNull()
        WeeklyReportBuilder.build(
            monday.toString(), end.toString(), thisWeek, lastWeek, targets,
            WeeklyReportBuilder.Body(w0, w1, bf0, bf1, uploads, stand, bodyAge, runCatching { ProfileStore.from(ctx).age }.getOrNull()),
            System.currentTimeMillis() / 1000L,
        )
    }

    // ------------------------------------------------------------------ JSON

    private fun toJson(r: WeeklyReport): JSONObject = JSONObject()
        .put("weekStart", r.weekStart).put("weekEnd", r.weekEnd).put("generatedAt", r.generatedAt).put("days", r.daysWithData)
        .put("wins", JSONArray(r.wins)).put("next", JSONArray(r.nextWeek))
        .put("lines", JSONArray().apply {
            r.lines.forEach { l ->
                put(JSONObject().put("key", l.key).put("label", l.label).put("unit", l.unit).put("dec", l.decimals)
                    .put("value", l.value ?: JSONObject.NULL).put("prev", l.previous ?: JSONObject.NULL)
                    .put("up", l.upIsGood ?: JSONObject.NULL))
            }
        })

    private fun fromJson(o: JSONObject?): WeeklyReport? {
        o ?: return null
        return runCatching {
            fun strs(a: JSONArray?) = (0 until (a?.length() ?: 0)).map { a!!.getString(it) }
            val la = o.getJSONArray("lines")
            val lines = (0 until la.length()).map { i ->
                val l = la.getJSONObject(i)
                WeeklyReport.Line(
                    l.getString("key"), l.getString("label"),
                    if (l.isNull("value")) null else l.getDouble("value"),
                    if (l.isNull("prev")) null else l.getDouble("prev"),
                    l.optString("unit"), if (l.isNull("up")) null else l.getBoolean("up"), l.optInt("dec", 0),
                )
            }
            WeeklyReport(o.getString("weekStart"), o.getString("weekEnd"), o.optLong("generatedAt"), lines,
                strs(o.optJSONArray("wins")), strs(o.optJSONArray("next")), o.optInt("days"))
        }.getOrNull()
    }
}
