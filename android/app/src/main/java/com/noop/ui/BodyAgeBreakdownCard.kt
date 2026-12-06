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
internal fun BodyAgeBreakdownCard(
    contributions: List<VitalityEngine.Contribution>,
    extras: BodyExtras.Values?,
    weekLabel: String? = null,
    // Fork: factors read from the last 7 days because the week was thin, and factors with no reading at all.
    fromLastSevenDays: List<String> = emptyList(),
    missing: List<String> = emptyList(),
) {
    if (contributions.isEmpty() && missing.isEmpty()) return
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
            // Fork: never drop a factor silently. Name what is not counted, and what used the last 7 days.
            fitnessAgeGapsLine(missing, fromLastSevenDays, weekLabel)?.let {
                Text(it, style = NoopType.footnote, color = Palette.statusWarning)
            }
            // Smart-scale upload status (weekly).
            val status = BodyExtras.scaleStatus(extras?.lastScaleAt, now)
            val rag = when (status) { 0 -> Rag.GREEN; 1 -> Rag.AMBER; else -> Rag.RED }
            val last = extras?.lastScaleAt
            RagTag(rag, if (last == null) "No smart-scale report yet" else "Smart scale: last report ${daysAgo(last, now)}")
            Text("Updated every day from the last 7 full days" + (weekLabel?.let { " ($it)" } ?: "") +
                ". A new scale report counts from the next day's update. Your blood test is not part of Fitness Age. " +
                "A wellness estimate from published risk studies, not a medical age.", style = NoopType.caption, color = Palette.textTertiary)
        }
    }
}

/** Fork: the missing and last-7-days factors as one plain sentence pair, or null when there are none. */
internal fun fitnessAgeGapsLine(missing: List<String>, fromLastSevenDays: List<String>, weekLabel: String?): String? {
    val week = weekLabel?.let { "the week of $it" } ?: "that week"
    val parts = buildList {
        if (missing.isNotEmpty()) add("Not counted: ${missing.joinToString(", ")}. There were no readings in $week or the last 7 days.")
        if (fromLastSevenDays.isNotEmpty()) add("From your last 7 days, because $week had fewer than 3 readings: ${fromLastSevenDays.joinToString(", ")}.")
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" ")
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
    "sleep" -> "Average sleep over the week. 7 to 8 hours is the low-risk range."
    "consistency" -> "How much your bedtimes and wake times move, the same measure as \"Regular bed and wake times\" in your sleep score. Within about 15 minutes takes years off; 90 minutes or more adds them."
    "hrv" -> "Weekly median overnight heart-rate variability against the norm for your age."
    "steps" -> "Average daily steps over the week. Benefit grows up to about 11,000."
    "bmi" -> "Body mass index from your profile, against published risk for each BMI band. Counts at half weight while " +
        "your cardio fitness is counted too, since fitness explains much of BMI's risk. Replaced by body fat once you upload a smart-scale report."
    "diet" -> "Your 7-day Nutrition Index from what you log in Nutrition. 50 is neutral; a healthier week takes up to about a year off, a poorer one adds up to about a year."
    "body_fat" -> x?.bodyFatPct?.let { "Median of your last 60 days of scale readings: ${String.format(Locale.US, "%.1f", it)}%. " +
        "Counts above ${BodyExtras.bodyFatReference(x?.female == true).roundToInt()}%." }
    "visceral_fat" -> x?.visceralFat?.let { "Visceral fat index ${it.roundToInt()}. Counts above 10." }
    "lean_mass" -> x?.ffmi?.let { "Lean mass index ${String.format(Locale.US, "%.1f", it)} kg/m². Counts below ${BodyExtras.ffmiReference(x?.female == true).roundToInt()}." }
    else -> null
}

/** Fork: a blood marker's name, with the stand-in it came from ("Fasting glucose (from HbA1c)"). */
internal fun bloodMarkerName(key: String, x: BodyExtras.Values?): String {
    val name = MarkerCatalog.definition(key)?.displayName ?: key
    val sub = x?.bloodSubstitutes?.get(key) ?: return name
    return "$name (from ${MarkerCatalog.definition(sub)?.displayName ?: sub})"
}

/** Fork: which markers the blood age came from. The blood age is shown on its own, not inside Fitness Age. */
internal fun bloodWeightLine(x: BodyExtras.Values?, chronoAge: Int): String {
    val p = x?.phenoAge ?: return "No blood age yet."
    return "Blood age ${p.roundToInt()} vs your age $chronoAge, from ${x.bloodUsed.size} of 9 markers " +
        "(${x.bloodUsed.joinToString(", ") { bloodMarkerName(it, x) }}). It is shown on its own and is not part of your Fitness Age."
}

/** Fork: what was missing or skipped from the blood test, or null when nothing was. */
internal fun bloodGapsLine(x: BodyExtras.Values?): String? {
    val miss = x?.phenoMissing ?: com.noop.analytics.PhenoAge.REQUIRED
    val bad = x?.bloodOutOfRange.orEmpty()
    val parts = buildList {
        if (x?.phenoAge == null && bad.isEmpty()) add("A blood age needs at least ${com.noop.analytics.PhenoAge.MIN_MARKERS} of these from one test: " +
            com.noop.analytics.PhenoAge.REQUIRED.joinToString(", ") { MarkerCatalog.definition(it)?.displayName ?: it } +
            ". HbA1c can stand in for fasting glucose, and eGFR for creatinine.")
        else if (miss.isNotEmpty()) add("Not on this test, so counted as average: ${miss.joinToString(", ") { MarkerCatalog.definition(it)?.displayName ?: it }}.")
        if (bad.isNotEmpty()) add("Skipped because the value looks out of range (usually a unit mix-up, check it in the Lab Book): " +
            bad.joinToString(", ") { MarkerCatalog.definition(it)?.displayName ?: it } + ".")
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" ")
}
