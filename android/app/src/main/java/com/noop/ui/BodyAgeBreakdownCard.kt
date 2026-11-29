package com.noop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.noop.analytics.BodyExtras
import com.noop.analytics.MarkerCatalog
import com.noop.analytics.VitalityEngine
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt

/** Years of Body Age one contribution adds (+) or takes off (−), the same maths as [VitalityEngine.compute]. */
internal fun contributionYears(c: VitalityEngine.Contribution): Double = c.lnHazard * 0.75 / (ln(2.0) / 8.0)

/**
 * Fork: what is pushing Body Age up or down. Each factor shows how many years it adds or takes off and its
 * share of the total pull, as a diverging bar (green = makes you younger, amber = older).
 */
@Composable
internal fun BodyAgeBreakdownCard(contributions: List<VitalityEngine.Contribution>, extras: BodyExtras.Values?, chronoAge: Int) {
    if (contributions.isEmpty()) return
    val years = contributions.map { it to contributionYears(it) }
    val totalAbs = years.sumOf { abs(it.second) }.takeIf { it > 1e-9 } ?: 1.0
    val net = years.sumOf { it.second }
    val now = System.currentTimeMillis() / 1000L
    NoopCard(padding = 18.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Overline("What moves your Fitness Age")
                Spacer(Modifier.weight(1f))
                Text(signedYears(net), style = NoopType.headline,
                    color = if (net <= 0) Palette.statusPositive else Palette.statusWarning)
            }
            Text("Each factor is compared with an average person your age. Green takes years off, amber adds them. " +
                "The % is that factor's share of the total pull.", style = NoopType.caption, color = Palette.textTertiary)
            FactorBreakdown(
                rows = years.sortedByDescending { abs(it.second) }.map { (c, y) ->
                    FactorRow(
                        label = c.label,
                        impact = -y,
                        valueText = "${signedYears(y)} · ${(abs(y) / totalAbs * 100).roundToInt()}%",
                        detail = factorNote(c.key, extras),
                    )
                },
                helpsLabel = "Younger", hurtsLabel = "Older",
            )
            // Smart-scale upload status (weekly) and blood age.
            val status = BodyExtras.scaleStatus(extras?.lastScaleAt, now)
            val rag = when (status) { 0 -> Rag.GREEN; 1 -> Rag.AMBER; else -> Rag.RED }
            val last = extras?.lastScaleAt
            RagTag(rag, if (last == null) "No smart-scale report yet" else "Smart scale: last report ${daysAgo(last, now)}")
            val pheno = extras?.phenoAge
            if (pheno != null) {
                Text("Blood age (PhenoAge) ${pheno.roundToInt()} vs your age $chronoAge" +
                    ((extras?.bloodRecency ?: 1.0).takeIf { it < 0.999 }?.let { ", counting at ${(it * 100).roundToInt()}% because the test is getting old" } ?: "") + ".",
                    style = NoopType.subhead, color = Palette.textSecondary)
            } else {
                val miss = extras?.phenoMissing ?: com.noop.analytics.PhenoAge.REQUIRED
                // Fork: an empty "missing" list means every marker is there but the panel didn't compute (more
                // than 3 months apart, or a value out of range after unit conversion). Say that, not "add  ...".
                Text(
                    if (miss.isEmpty()) "Blood age isn't counted yet: your nine blood markers are more than 3 months apart, or one " +
                        "value looks out of range (usually a unit mix-up). Check them in the Lab Book."
                    else "Blood age isn't counted yet. Still needed from one blood test: " +
                        "${miss.joinToString(", ") { MarkerCatalog.definition(it)?.displayName ?: it }}.",
                    style = NoopType.caption, color = Palette.textTertiary,
                )
            }
            Text("Live: a new blood test or scale report counts straight away. A wellness estimate from published risk studies, not a medical age.", style = NoopType.caption, color = Palette.textTertiary)
        }
    }
}

private fun signedYears(y: Double): String {
    val r = (abs(y) * 10).roundToInt() / 10.0
    if (r < 0.05) return "±0 yrs"
    return (if (y > 0) "+" else "−") + String.format(Locale.US, "%.1f", r) + " yrs"
}

private fun daysAgo(ts: Long, now: Long): String {
    val d = ((now - ts) / 86_400L).toInt()
    return when { d <= 0 -> "today"; d == 1 -> "yesterday"; else -> "$d days ago" }
}

private fun factorNote(key: String, x: BodyExtras.Values?): String? = when (key) {
    "rhr" -> "Sleeping resting heart rate, converted to a seated value. Every 10 bpm above 65 adds risk."
    "vo2max" -> "Estimated cardio fitness against the average for your age and sex. The strongest single factor."
    "sleep" -> "Average sleep. 7 to 8 hours is the low-risk range."
    "consistency" -> "How regular your sleep is."
    "hrv" -> "Overnight heart-rate variability against the norm for your age."
    "steps" -> "Average daily steps. Benefit grows up to about 11,000."
    "bmi" -> "Body mass index from your profile. Replaced by body fat once you upload a smart-scale report."
    "body_fat" -> x?.bodyFatPct?.let { "Median of your last 60 days of scale readings: ${String.format(Locale.US, "%.1f", it)}%. " +
        "Counts above ${BodyExtras.bodyFatReference(x?.female == true).roundToInt()}%." }
    "visceral_fat" -> x?.visceralFat?.let { "Visceral fat index ${it.roundToInt()}. Counts above 10." }
    "lean_mass" -> x?.ffmi?.let { "Lean mass index ${String.format(Locale.US, "%.1f", it)} kg/m². Counts below ${BodyExtras.ffmiReference(x?.female == true).roundToInt()}." }
    "blood" -> x?.phenoAge?.let { "Blood age ${it.roundToInt()} from your latest blood panel." }
    else -> null
}
