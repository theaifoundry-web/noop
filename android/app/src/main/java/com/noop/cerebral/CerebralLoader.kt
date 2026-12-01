package com.noop.cerebral

import android.content.Context
import com.noop.analytics.HrZones
import com.noop.data.DailyMetric
import com.noop.data.WhoopRepository
import com.noop.data.WorkoutRow
import com.noop.ingest.ActivityFileImporter
import com.noop.ingest.LiftingImporter
import com.noop.nutrition.NutrientMetric
import com.noop.nutrition.NutritionStore
import com.noop.ui.ProfileStore
import com.noop.ui.WorkoutEditing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import kotlin.math.roundToInt

/**
 * Fork: gathers everything the Cerebral score needs for the last 7 days, from where each fact already
 * lives: ticks and symptoms from [CerebralStore], water and protein from Nutrition, workouts (with their
 * heart-rate zone minutes) from the Workouts data, sleep, HRV and resting HR from the band, and the stand-up
 * check from the Lab Book. The tab, the Today headline and the coach all call [load], so they show one number.
 */
object CerebralLoader {

    data class DayView(
        val day: String,
        val habits: List<CerebralScore.HabitState>,
        val workouts: List<CerebralScore.WorkoutInput>,
        val symptoms: List<CerebralSymptom>,
        val markers: CerebralScore.Markers,
        val result: CerebralScore.DayResult,
        /** False for days before the user started the tab: shown, but left out of the rolling score. */
        val counts: Boolean,
        val waterMl: Double,
        val waterTargetMl: Double,
        val zone2Min: Double,
    )

    data class State(
        val rolling: Double?,
        /** Newest first: index 0 is today. */
        val days: List<DayView>,
        val latestStandUpRise: Double?,
    ) {
        val today: DayView? get() = days.firstOrNull()
    }

    private fun median(a: List<Double>): Double? {
        if (a.isEmpty()) return null
        val s = a.sorted(); val n = s.size
        return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2.0
    }

    private val STRENGTH_WORDS = listOf("strength", "weight", "lift", "functional", "core", "squat", "deadlift", "leg")

    fun isStrength(sport: String): Boolean {
        val s = sport.lowercase()
        return STRENGTH_WORDS.any { s.contains(it) }
    }

    /** The day's workouts, each as Cerebral sees it, newest data path (same sources and dedup the Workouts tab uses). */
    private suspend fun workoutsByDay(
        ctx: Context,
        repo: WhoopRepository,
        activeStrapId: String,
        from: LocalDate,
        to: LocalDate,
    ): Map<String, List<CerebralScore.WorkoutInput>> {
        val zone = CerebralStore.zone()
        val fromSec = from.atStartOfDay(zone).toEpochSecond()
        val toSec = to.plusDays(1).atStartOfDay(zone).toEpochSecond()
        val rows = runCatching {
            val whoop = repo.workoutsUnion(activeStrapId, fromSec, toSec)
            val imported = repo.workouts("apple-health", fromSec, toSec) + repo.workouts("health-connect", fromSec, toSec) +
                repo.workouts(ActivityFileImporter.SOURCE_ID, fromSec, toSec) + repo.workouts(LiftingImporter.SOURCE_ID, fromSec, toSec)
            val detected = repo.detectedWorkoutsUnion(activeStrapId, fromSec, toSec)
            val markers = repo.dismissedDetectedUnion(activeStrapId)
            WorkoutEditing.dedupCrossSource(WorkoutEditing.filterDismissed(whoop + imported + detected, markers))
        }.getOrDefault(emptyList())
        if (rows.isEmpty()) return emptyMap()
        val zoneSet = ProfileStore.from(ctx).hrZoneSet
        val out = HashMap<String, MutableList<CerebralScore.WorkoutInput>>()
        for (w in rows.sortedBy { it.startTs }) {
            val day = CerebralStore.dayKey(w.startTs)
            out.getOrPut(day) { ArrayList() } += CerebralScore.WorkoutInput(
                label = WorkoutEditing.displaySport(w.sport),
                durationMin = (w.durationS ?: (w.endTs - w.startTs).toDouble()) / 60.0,
                zoneMinutes = zoneMinutes(repo, activeStrapId, w, zoneSet),
                strength = isStrength(w.sport) || w.source == LiftingImporter.SOURCE_ID,
            )
        }
        return out
    }

    /** Per-zone minutes from the band's samples during the workout (the same accounting the Workouts tab uses). */
    private suspend fun zoneMinutes(repo: WhoopRepository, activeStrapId: String, w: WorkoutRow, zoneSet: com.noop.analytics.HrZoneSet): List<Double>? {
        if (w.endTs <= w.startTs) return null
        val ids = WhoopRepository.workoutHrDeviceIds(w.source, w.deviceId, activeStrapId)
        val samples = runCatching { repo.hrSamplesFor(ids, w.startTs, w.endTs) }.getOrDefault(emptyList())
        if (samples.isEmpty()) return null
        val minutes = HrZones.timeInZone(samples, zoneSet).seconds.map { it / 60.0 }
        return if (minutes.any { it > 0.0 }) minutes else null
    }

    /** The band's average heart rate in the 5 minutes either side of [ts], for a symptom snapshot. */
    suspend fun heartRateAround(repo: WhoopRepository, activeStrapId: String, ts: Long): Double? = withContext(Dispatchers.IO) {
        val s = runCatching { repo.hrSamplesUnion(activeStrapId, ts - 300, ts + 300, limit = 2_000) }.getOrDefault(emptyList())
        s.filter { it.bpm in 30..230 }.map { it.bpm.toDouble() }.takeIf { it.isNotEmpty() }?.average()
    }

    /** Stand-up checks as (takenAt, sustained rise), oldest first. */
    private suspend fun standUps(repo: WhoopRepository): List<Pair<Long, Double>> =
        runCatching { repo.labMarkersByKey("my-whoop", "ortho_hr_rise") }.getOrDefault(emptyList())
            .mapNotNull { r -> r.value?.let { r.takenAt to it } }.sortedBy { it.first }

    suspend fun load(ctx: Context, repo: WhoopRepository, activeStrapId: String, today: LocalDate = LocalDate.now(CerebralStore.zone())): State =
        withContext(Dispatchers.IO) {
            val from = today.minusDays((CerebralScore.WINDOW_DAYS - 1).toLong())
            val startDay = CerebralStore.startDay(ctx)
            val habits = CerebralStore.activeHabits(ctx)
            val totals = runCatching { NutritionStore.dayTotals(ctx, repo, from.toString(), today.toString()) }
                .getOrDefault(emptyList()).associateBy { it.day }
            val waterTarget = NutritionStore.target(ctx, NutrientMetric.WATER)
            val proteinTarget = NutritionStore.target(ctx, NutrientMetric.PROTEIN)
            val allDays: List<DailyMetric> = runCatching { repo.daysMerged(activeStrapId) }.getOrDefault(emptyList())
            val byDay = allDays.associateBy { it.day }
            val workouts = workoutsByDay(ctx, repo, activeStrapId, from, today)
            val symptoms = CerebralStore.symptomsBetween(ctx, from.toString(), today.toString()).groupBy { it.day }
            val checks = standUps(repo)
            val zone = CerebralStore.zone()

            val views = (0 until CerebralScore.WINDOW_DAYS).map { back ->
                val d = today.minusDays(back.toLong())
                val key = d.toString()
                val ticks = CerebralStore.ticks(ctx, key)
                val dayW = workouts[key].orEmpty()
                val z2 = dayW.sumOf { it.zone(2) }
                val t = totals[key]
                val waterMl = t?.waterMl ?: 0.0
                val metric = byDay[key]
                val endSec = d.plusDays(1).atStartOfDay(zone).toEpochSecond()
                val startSec = d.atStartOfDay(zone).toEpochSecond()
                val checkToday = checks.lastOrNull { it.first in startSec until endSec }
                val states = habits.map { h ->
                    when (h.kind) {
                        HabitKind.MANUAL -> CerebralScore.HabitState(h, if ((ticks[h.id] ?: 0) > 0) 1.0 else 0.0)
                        HabitKind.COUNTER -> {
                            val n = ticks[h.id] ?: 0
                            // Fork: say how many the band counted by itself, so a wearer can tell its count from their taps.
                            val auto = if (h.id == "desk_resets") CerebralStore.autoDeskResets(ctx, key).coerceAtMost(n) else 0
                            CerebralScore.HabitState(h, (n.toDouble() / h.target.coerceAtLeast(1)).coerceAtMost(1.0),
                                "$n of ${h.target}" + if (auto > 0) " ($auto counted by the band)" else "")
                        }
                        HabitKind.AUTO_WATER -> {
                            val c = if (waterTarget > 0) (waterMl / waterTarget).coerceIn(0.0, 1.0) else 0.0
                            CerebralScore.HabitState(h, c, "${(waterMl / 1000.0).let { String.format(java.util.Locale.US, "%.1f", it) }} of ${String.format(java.util.Locale.US, "%.1f", waterTarget / 1000.0)} L")
                        }
                        HabitKind.AUTO_ZONE2 -> CerebralScore.HabitState(h, (z2 / CerebralScore.ZONE2_GOAL_MIN).coerceIn(0.0, 1.0),
                            "${z2.roundToInt()} of ${CerebralScore.ZONE2_GOAL_MIN.toInt()} min")
                        HabitKind.AUTO_PROTEIN -> {
                            val p = t?.proteinG ?: 0.0
                            val manual = (ticks[h.id] ?: 0) > 0
                            val c = when {
                                manual -> 1.0
                                proteinTarget > 0 && p > 0 -> (p / proteinTarget).coerceIn(0.0, 1.0)
                                else -> 0.0
                            }
                            CerebralScore.HabitState(h, c, if (p > 0) "${p.roundToInt()} of ${proteinTarget.roundToInt()} g" else null)
                        }
                        HabitKind.AUTO_SLEEP -> {
                            val hrs = (metric?.totalSleepMin ?: 0.0) / 60.0
                            CerebralScore.HabitState(h, (hrs / CerebralScore.SLEEP_GOAL_H).coerceIn(0.0, 1.0),
                                if (hrs > 0) String.format(java.util.Locale.US, "%.1f h", hrs) else "no night yet")
                        }
                        HabitKind.AUTO_STANDUP -> CerebralScore.HabitState(h, if (checkToday != null) 1.0 else 0.0,
                            checkToday?.let { "+${it.second.roundToInt()} bpm" })
                    }
                }
                val prior = allDays.filter { it.day < key && it.day >= d.minusDays(30).toString() }
                val hrvMed = median(prior.mapNotNull { it.avgHrv })
                val rhrMed = median(prior.mapNotNull { it.restingHr?.toDouble() })
                val rise = checks.lastOrNull { it.first < endSec && it.first >= endSec - 3 * 86_400L }?.second
                val markers = CerebralScore.Markers(
                    standUpRise = rise,
                    hrvRatio = if (hrvMed != null && hrvMed > 0 && metric?.avgHrv != null && prior.size >= 5) metric.avgHrv / hrvMed else null,
                    rhrDelta = if (rhrMed != null && metric?.restingHr != null && prior.size >= 5) metric.restingHr - rhrMed else null,
                )
                val daySymptoms = symptoms[key].orEmpty().sortedBy { it.ts }
                val result = CerebralScore.day(CerebralScore.DayInput(key, states, dayW, daySymptoms.map { it.severity }, markers))
                DayView(key, states, dayW, daySymptoms, markers, result, counts = key >= startDay,
                    waterMl = waterMl, waterTargetMl = waterTarget, zone2Min = z2)
            }
            State(
                rolling = CerebralScore.rolling(views.map { if (it.counts) it.result.score else null }),
                days = views,
                latestStandUpRise = checks.lastOrNull()?.second,
            )
        }

    /** A plain-text summary for the coach: rolling score, today's checklist with ids, symptoms with ids, the week. */
    fun coachSummary(s: State): String {
        val sb = StringBuilder("<cerebral>\n")
        sb.append("The Cerebral tab tracks the user's routine for better blood flow to the brain, their symptoms, and a score. ")
        sb.append("Cerebral score (rolling 7 days, recent days weighted more, today about 25%): ${s.rolling?.roundToInt() ?: "not enough data"}/100.\n")
        s.today?.let { t ->
            sb.append("Today ${t.day}: day score ${t.result.score.roundToInt()} (effort ${t.result.effort.roundToInt()}, symptoms ${t.result.symptoms.roundToInt()}, band markers ${t.result.markers?.roundToInt() ?: "none"}).\n")
            sb.append("Checklist today (id: state). Items marked auto fill themselves from other tabs and the band; never tick those:\n")
            t.habits.forEach { h ->
                val state = when {
                    h.done -> "done"
                    h.credit > 0 -> "${(h.credit * 100).roundToInt()}%"
                    else -> "not done"
                }
                sb.append("- ${h.habit.id} (${h.habit.label}${if (h.habit.isAuto) ", auto" else if (h.habit.kind == HabitKind.COUNTER) ", counter" else ""}): $state${h.detail?.let { " [$it]" } ?: ""}\n")
            }
            if (t.workouts.isNotEmpty()) sb.append("Workouts today: " + t.result.workoutImpacts.joinToString("; ") { "${it.label} ${if (it.points >= 0) "+" else ""}${String.format(java.util.Locale.US, "%.1f", it.points)} effort pts (${it.reason})" } + "\n")
            sb.append(if (t.symptoms.isEmpty()) "Symptoms today: none logged\n" else "Symptoms today:\n" + t.symptoms.joinToString("\n") { symptomLine(it) } + "\n")
            if (t.result.contributions.isNotEmpty()) sb.append("What moved today's score: " + t.result.contributions.take(8).joinToString("; ") {
                "${it.label} ${if (it.points >= 0) "+" else ""}${String.format(java.util.Locale.US, "%.1f", it.points)} (${it.detail})"
            } + "\n")
        }
        sb.append("Last 7 days (day: day score, symptoms): " + s.days.joinToString("; ") { d ->
            "${d.day}: ${if (d.counts) d.result.score.roundToInt().toString() else "before start"}, ${d.symptoms.size} symptoms"
        } + "\n")
        s.latestStandUpRise?.let { sb.append("Latest stand-up heart-rate rise: +${it.roundToInt()} bpm.\n") }
        sb.append("</cerebral>")
        return sb.toString()
    }

    fun symptomLine(s: CerebralSymptom): String {
        val t = java.time.Instant.ofEpochSecond(s.ts).atZone(CerebralStore.zone()).toLocalTime()
        return "id=${s.id} ${s.day} ${String.format(java.util.Locale.US, "%02d:%02d", t.hour, t.minute)} ${s.name}, severity ${s.severity}/5" +
            (s.trigger?.let { ", trigger ${it.label.lowercase()}" } ?: "") + (s.note?.let { ", note \"$it\"" } ?: "") +
            (s.hrBpm?.let { ", heart rate around it ${it.roundToInt()} bpm" } ?: "")
    }
}
