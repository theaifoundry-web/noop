package com.noop.ai

import android.content.Context
import com.noop.analytics.BodyExtras
import com.noop.analytics.BodyExtrasLoader
import com.noop.analytics.FitnessAgeEngine
import com.noop.analytics.IntelligenceEngine
import com.noop.analytics.MarkerCatalog
import com.noop.analytics.RestInputs
import com.noop.analytics.RestScorer
import com.noop.analytics.VitalityEngine
import com.noop.data.DailyMetric
import com.noop.data.WhoopRepository
import com.noop.ui.ProfileStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * Fork: everything the merged coach should know beyond food: the old Coach's day table and patterns,
 * last night's sleep-score breakdown, Body Age factors, blood and smart-scale values, stand-up tests
 * and the latest weekly report. Plain text, numbers rounded.
 */
object CoachHealthContext {

    private fun f1(v: Double) = String.format(Locale.US, "%.1f", v)
    private fun day(ts: Long) = Instant.ofEpochSecond(ts).atZone(ZoneId.systemDefault()).toLocalDate().toString()

    private fun median(a: List<Double>): Double? {
        if (a.isEmpty()) return null
        val s = a.sorted(); val n = s.size
        return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2.0
    }

    /** Body Age factors from the last 7 days, aggregated the way the Health screen and the engine do. */
    fun bodyAgeContributions(days: List<DailyMetric>, profile: ProfileStore, extras: BodyExtras.Values?): List<VitalityEngine.Contribution> {
        val last7 = days.takeLast(7)
        val nights = last7.mapNotNull { it.totalSleepMin }.map { it / 60.0 }.filter { it > 0 }
        return VitalityEngine.contributions(VitalityEngine.Inputs(
            chronoAge = profile.age.toDouble(),
            restingHR = median(last7.mapNotNull { it.restingHr?.toDouble() }),
            sleepHours = if (nights.isEmpty()) null else nights.average(),
            sleepConsistency = VitalityEngine.sleepConsistency(nights),
            rmssd = median(last7.mapNotNull { it.avgHrv }),
            rmssdNorm = VitalityEngine.rmssdNorm(profile.age.toDouble()),
            steps = last7.mapNotNull { it.steps?.toDouble() }.takeIf { it.isNotEmpty() }?.average(),
            bmi = VitalityEngine.bmiOrNull(profile.weightKg, profile.heightCm),
            restingHRIsSleeping = true,
            vo2max = runCatching { IntelligenceEngine.weeklyVo2max(last7, profile.toUserProfile()) }.getOrNull(),
            expectedVO2max = FitnessAgeEngine.expectedVO2max(profile.age.toDouble(), profile.sex),
            extras = extras,
        ))
    }

    suspend fun build(ctx: Context, repo: WhoopRepository, activeStrapId: String): String = withContext(Dispatchers.IO) {
        val sb = StringBuilder("<health_context>\n")
        val profile = ProfileStore.from(ctx)
        sb.append("Profile: age ${profile.age}, sex ${profile.sex}, height ${profile.heightCm.roundToInt()} cm, weight ${f1(profile.weightKg)} kg.\n")
        sb.append("Known condition (from the user): low blood pressure with reduced blood flow to the brain on standing (orthostatic intolerance).\n\n")

        // Old Coach context: day table, workouts, stress, patterns.
        runCatching { AiCoach(repo, { activeStrapId }).fullContextForMergedCoach(ctx) }.getOrNull()?.let { sb.append(it).append("\n\n") }

        val days = runCatching { repo.daysMerged(activeStrapId) }.getOrDefault(emptyList())
        // Last night's sleep-score breakdown.
        days.lastOrNull { it.totalSleepMin != null && it.efficiency != null }?.let { d ->
            val s = RestInputs.get(d.day)
            val parts = RestScorer.parts((d.totalSleepMin ?: 0.0) * 60, d.efficiency ?: 0.0, (d.deepMin ?: 0.0) * 60, (d.remMin ?: 0.0) * 60,
                s?.needHours, s?.consistency, s?.windDown)
            if (parts.isNotEmpty()) {
                sb.append("SLEEP SCORE ${d.day}: ${parts.sumOf { it.points }.roundToInt()}/100. Parts (earned/max points): ")
                sb.append(parts.joinToString("; ") { "${it.label} ${it.points.roundToInt()}/${it.maxPoints.roundToInt()}" + if (it.missing) " (not enough nights, neutral)" else "" })
                s?.preSleepHr?.let { sb.append(". Heart rate 30 min before sleep ${it.roundToInt()} bpm vs asleep ${d.restingHr ?: "?"} bpm") }
                sb.append(".\n")
            }
        }
        // Body Age.
        val extras = BodyExtrasLoader.load(repo, System.currentTimeMillis() / 1000L, profile.heightCm, profile.sex, profile.age.toDouble())
        runCatching {
            // Fork: the SAME live number the app shows (FitnessAgeLive), the stored weekly value only as a fallback,
            // so the coach never quotes a different Fitness Age from the screen next to it.
            val live = runCatching {
                com.noop.ui.FitnessAgeLive.inputs(days, profile, extras).let { if (profile.age > 0) VitalityEngine.compute(it)?.bodyAge else null }
            }.getOrNull()
            val bodyAge = live ?: repo.latestMetricComputedUnion(activeStrapId, "body_age")?.value
            val contribs = bodyAgeContributions(days, profile, extras)
            if (bodyAge != null || contribs.isNotEmpty()) {
                sb.append("FITNESS AGE (the app's one age number, also called Body Age): ${bodyAge?.roundToInt() ?: "not computed yet"} (real age ${profile.age}). Factors in years (+ older, − younger): ")
                sb.append(contribs.sortedByDescending { abs(it.lnHazard) }.joinToString("; ") { c ->
                    val y = c.lnHazard * 0.75 / (ln(2.0) / 8.0)
                    "${c.label} ${if (y >= 0) "+" else "−"}${f1(abs(y))}"
                })
                sb.append(".\n")
            }
        }
        extras?.phenoAge?.let { sb.append("BLOOD AGE (PhenoAge): ${it.roundToInt()} from the blood test of ${extras?.bloodTakenAt?.let { t -> day(t) } ?: "?"}, " +
            "using ${extras?.bloodUsed?.size ?: 0} of 9 markers (${extras?.bloodUsed?.joinToString(", ")}" +
            "${extras?.bloodSubstitutes?.takeIf { s -> s.isNotEmpty() }?.entries?.joinToString(prefix = "; stand-ins: ") { (k, v) -> "$k from $v" } ?: ""}). " +
            "Blood counts for ${((extras?.bloodWeight ?: 0.0) * 100).roundToInt()}% of Fitness Age (25% max for a full, recent panel); " +
            "missing markers count as average: ${extras?.phenoMissing?.joinToString(", ")?.ifEmpty { "none" }}.\n") }
        if (extras != null && extras.phenoAge == null) sb.append("No blood age counted (Fitness Age uses band and scale factors only); markers not found: ${extras.phenoMissing.joinToString(", ")}.\n")
        extras?.let { sb.append("Smart-scale report: ${it.lastScaleAt?.let { t -> "last ${day(t)}" } ?: "none uploaded"} (weekly uploads expected).\n") }

        // Lab Book values (blood + body + stand-up), latest per marker plus the previous one for trend.
        runCatching {
            val rows = BodyExtrasLoader.labRows(repo) + repo.labMarkersByCategory(BodyExtrasLoader.LAB_DEVICE_ID, com.noop.analytics.LabMarkerCategory.BLOOD_PRESSURE.raw)
            if (rows.isNotEmpty()) {
                sb.append("\nLAB BOOK (from the user's own reports; latest, previous):\n")
                rows.groupBy { it.markerKey }.toSortedMap().forEach { (k, rs) ->
                    val sorted = rs.sortedByDescending { it.takenAt }
                    val name = MarkerCatalog.definition(k)?.displayName ?: k.replace('_', ' ')
                    val cur = sorted.first()
                    val v = cur.value?.let { "${f1(it)} ${cur.unit}" } ?: (cur.valueText ?: "—")
                    val prev = sorted.getOrNull(1)?.let { p -> " (prev ${p.value?.let { f1(it) } ?: p.valueText} on ${p.day})" } ?: ""
                    val ref = cur.referenceText?.let { " [report range $it]" } ?: ""
                    sb.append("- $name: $v on ${cur.day}$ref$prev\n")
                }
            }
        }
        // Latest weekly report.
        runCatching { com.noop.analytics.WeeklyReportStore.latest(ctx) }.getOrNull()?.let { r ->
            sb.append("\nLATEST WEEKLY REPORT (${r.weekStart} to ${r.weekEnd}):\n").append(r.plainText()).append("\n")
        }
        sb.append("</health_context>")
        sb.toString()
    }
}
