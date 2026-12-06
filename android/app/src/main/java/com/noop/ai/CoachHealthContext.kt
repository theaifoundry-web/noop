package com.noop.ai

import android.content.Context
import com.noop.analytics.BodyExtrasLoader
import com.noop.analytics.MarkerCatalog
import com.noop.analytics.RestInputs
import com.noop.analytics.RestScorer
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
            // Fork: the SAME weekly number the app shows (FitnessAgeLive), the stored weekly value only as a fallback,
            // so the coach never quotes a different Fitness Age from the screen next to it.
            val fa = runCatching { com.noop.ui.FitnessAgeLive.load(repo, activeStrapId, days, profile, ctx) }.getOrNull()
            val bodyAge = fa?.result?.bodyAge ?: repo.latestMetricComputedUnion(activeStrapId, "body_age")?.value
            val contribs = fa?.contributions.orEmpty()
            if (bodyAge != null || contribs.isNotEmpty()) {
                sb.append("FITNESS AGE (the app's one age number, also called Body Age; updated daily from the 7 days ending ${fa?.weekEnd ?: "?"}, blood test not included): ${bodyAge?.roundToInt() ?: "not computed yet"} (real age ${profile.age}). Factors in years (+ older, − younger): ")
                sb.append(contribs.sortedByDescending { abs(it.lnHazard) }.joinToString("; ") { c ->
                    val y = c.lnHazard * 0.75 / (ln(2.0) / 8.0)
                    "${c.label} ${if (y >= 0) "+" else "−"}${f1(abs(y))}"
                })
                sb.append(".\n")
                // Fork: name what is not in it, so the coach never explains a factor that was not counted.
                com.noop.ui.fitnessAgeGapsLine(fa?.missing.orEmpty(), fa?.fromLastSevenDays.orEmpty(), null)?.let { sb.append("Fitness Age gaps: $it\n") }
            }
        }
        extras?.phenoAge?.let { sb.append("BLOOD AGE (PhenoAge): ${it.roundToInt()} from the blood test of ${extras?.bloodTakenAt?.let { t -> day(t) } ?: "?"}, " +
            "using ${extras?.bloodUsed?.size ?: 0} of 9 markers (${extras?.bloodUsed?.joinToString(", ")}" +
            "${extras?.bloodSubstitutes?.takeIf { s -> s.isNotEmpty() }?.entries?.joinToString(prefix = "; stand-ins: ") { (k, v) -> "$k from $v" } ?: ""}). " +
            "It is shown on its own and is not part of Fitness Age; " +
            "missing markers count as average: ${extras?.phenoMissing?.joinToString(", ")?.ifEmpty { "none" }}.\n") }
        if (extras != null && extras.phenoAge == null) sb.append("No blood age yet; markers not found: ${extras.phenoMissing.joinToString(", ")}.\n")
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
