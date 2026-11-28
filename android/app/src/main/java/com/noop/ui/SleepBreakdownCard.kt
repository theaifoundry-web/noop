package com.noop.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.noop.analytics.RestInputs
import com.noop.analytics.RestScorer
import com.noop.analytics.SleepTiming
import com.noop.data.DailyMetric
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Fork: what made up this night's sleep score. Each part shows the points it earned out of what it can
 * earn, and how many points it cost you (as a share of the 100). Below it, the heart-rate wind-down
 * before sleep: the median heart rate in the 30 minutes before you fell asleep against your sleeping
 * resting heart rate, with a 30-night trend.
 */
@Composable
internal fun SleepScoreBreakdownCard(days: List<DailyMetric>, wakeDay: String?) {
    val daily = days.lastOrNull { it.day == wakeDay } ?: return
    val tst = daily.totalSleepMin ?: return
    val eff = daily.efficiency ?: return
    if (tst <= 0) return
    val stored = RestInputs.get(daily.day)
    val parts = RestScorer.parts(
        asleepSeconds = tst * 60.0, efficiency = eff,
        deepSeconds = (daily.deepMin ?: 0.0) * 60.0, remSeconds = (daily.remMin ?: 0.0) * 60.0,
        sleepNeedHours = stored?.needHours, consistency = stored?.consistency, windDown = stored?.windDown,
    )
    if (parts.isEmpty()) return
    var expanded by rememberSaveable { mutableStateOf(false) }
    val total = parts.sumOf { it.points }
    val colors = listOf(Palette.sleepDeep, Palette.accent, Palette.sleepREM, Palette.statusPositive, Palette.metricCyan)

    NoopCard(padding = 18.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Overline("What made up this score")
                Spacer(Modifier.weight(1f))
                Text("${total.roundToInt()} / 100", style = NoopType.headline, color = Palette.textPrimary)
            }
            StackedScoreBar(
                parts = parts.mapIndexed { i, p -> StackPart("${shortLabel(p.key)} ${p.points.roundToInt()}", p.points, colors[i % colors.size]) },
                total = 100.0,
            )
            val lostRank = parts.filter { it.lost > 0.5 }.sortedByDescending { it.lost }
            if (lostRank.isNotEmpty()) {
                val top = lostRank.first()
                Text("Biggest drag: ${top.label.lowercase(Locale.getDefault())}, which cost ${top.lost.roundToInt()} points (${pct(top.lost)} of the score).",
                    style = NoopType.subhead, color = Palette.textSecondary)
            }
            FactorBreakdown(
                rows = parts.map { p ->
                    // Impact around the middle of each part: earning more than half its points helps,
                    // less than half holds the score back. The bar length is the points above or below half.
                    FactorRow(
                        label = p.label,
                        impact = p.points - p.maxPoints / 2.0,
                        valueText = "${p.points.roundToInt()} of ${p.maxPoints.roundToInt()} pts",
                        detail = if (p.missing) "Not enough nights yet, so this counts as average for now." else
                            "Lost ${p.lost.roundToInt()} pts, ${pct(p.lost)} of the score. ${partWhy(p.key, daily, stored)}",
                        muted = p.missing,
                    )
                },
                helpsLabel = "Earning", hurtsLabel = "Losing",
            )
            Text(
                if (expanded) "Hide heart-rate wind-down" else "Show heart-rate wind-down before sleep",
                style = NoopType.subhead, color = Palette.accent,
                modifier = Modifier.clickable { expanded = !expanded }.padding(vertical = 4.dp),
            )
            if (expanded) PreSleepHrSection(days, daily, stored)
        }
    }
}

@Composable
private fun PreSleepHrSection(days: List<DailyMetric>, daily: DailyMetric, stored: RestInputs.Inputs?) {
    val pre = stored?.preSleepHr
    val rhr = daily.restingHr?.toDouble()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Overline("Heart rate before sleep")
        if (pre != null && rhr != null) {
            val dip = SleepTiming.dip(pre, rhr)
            Text("${pre.roundToInt()} bpm in the 30 minutes before you fell asleep, ${rhr.roundToInt()} bpm once asleep " +
                "(a ${((dip ?: 0.0) * 100).roundToInt()}% drop).", style = NoopType.subhead, color = Palette.textPrimary)
        } else {
            Text("Not measured for this night (the band needs about 10 minutes of heart rate before you fell asleep).",
                style = NoopType.subhead, color = Palette.textSecondary)
        }
        Text("A heart rate that has already settled before bed means your body started winding down: in studies, " +
            "a higher heart rate before and at sleep onset goes with lighter, shorter sleep. A drop of 15% or more " +
            "into sleep earns full credit here, 5% or less earns none. Late meals, alcohol, hard evening exercise and " +
            "screens tend to keep it up.", style = NoopType.caption, color = Palette.textTertiary)
        val recent = days.takeLast(30)
        val fmt = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
        val labels = recent.map { runCatching { LocalDate.parse(it.day).format(fmt) }.getOrDefault(it.day) }
        TrendLines(
            series = listOf(
                TrendSeries("Before sleep", recent.map { RestInputs.get(it.day)?.preSleepHr }, Palette.statusWarning),
                TrendSeries("Asleep", recent.map { it.restingHr?.toDouble() }, Palette.sleepDeep),
            ),
            xLabels = labels,
            height = 130.dp,
        )
    }
}

private fun pct(points: Double): String = "${points.roundToInt()}%"

private fun shortLabel(key: String): String = when (key) {
    "duration" -> "Duration"
    "efficiency" -> "Efficiency"
    "restorative" -> "Deep+REM"
    "consistency" -> "Regularity"
    "winddown" -> "Wind-down"
    else -> key
}

private fun partWhy(key: String, d: DailyMetric, s: RestInputs.Inputs?): String = when (key) {
    "duration" -> {
        val h = (d.totalSleepMin ?: 0.0) / 60.0
        val need = s?.needHours
        "You slept ${hm(h)}" + (need?.let { " against a need of ${hm(it)}." } ?: ".")
    }
    "efficiency" -> "You were asleep ${((d.efficiency ?: 0.0) * 100).roundToInt()}% of your time in bed. 95% or more earns full credit."
    "restorative" -> "Deep ${(d.deepMin ?: 0.0).roundToInt()} min, REM ${(d.remMin ?: 0.0).roundToInt()} min."
    "consistency" -> "Based on how much your real bedtimes and wake times moved over the last 4 weeks. Within about 15 minutes earns full credit."
    "winddown" -> "How far your heart rate dropped from the half hour before sleep into sleep."
    else -> ""
}

private fun hm(h: Double): String {
    val m = (h * 60).roundToInt()
    return "${m / 60} h ${m % 60} min"
}
