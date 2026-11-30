package com.noop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.noop.nutrition.DayTotals
import com.noop.nutrition.NutrientMetric
import com.noop.nutrition.NutritionPace
import com.noop.nutrition.NutritionStore
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

internal enum class TrendRange(val label: String, val days: Int, val weekly: Boolean) {
    W1("1W", 7, false), M1("1M", 30, false), M3("3M", 91, true), M6("6M", 182, true), Y1("1Y", 365, true)
}

/** One plotted bar: a day, or a week (average of its logged days). */
private data class TrendBucket(val start: LocalDate, val value: Double, val loggedDays: Int, val days: Int)

@Composable
internal fun NutritionTrendsTab(viewModel: AppViewModel) {
    val context = LocalContext.current
    val changes by NutritionStore.changes.collectAsStateWithLifecycle()
    val tick = rememberMinuteTick()
    var rangeName by rememberSaveable { mutableStateOf(TrendRange.W1.name) }
    var metricName by rememberSaveable { mutableStateOf(NutrientMetric.CALORIES.name) }
    val range = TrendRange.valueOf(rangeName)
    val metric = NutrientMetric.valueOf(metricName)

    val today = LocalDate.now(NutritionStore.zone())
    val from = today.minusDays((range.days - 1).toLong())
    var totals by remember { mutableStateOf<List<DayTotals>>(emptyList()) }
    LaunchedEffect(changes, rangeName, today) {
        totals = runCatching { NutritionStore.dayTotals(context, viewModel.repo, from.toString(), today.toString()) }.getOrDefault(emptyList())
    }
    val targets = remember(changes) { NutrientMetric.entries.associateWith { NutritionStore.target(context, it) } }
    val target = targets[metric] ?: 0.0
    val window = remember(changes) { NutritionStore.paceWindow(context) }
    val nowMinute = remember(tick) { LocalTime.now(NutritionStore.zone()).let { it.hour * 60 + it.minute } }
    val todayPace = NutritionPace.elapsedFraction(nowMinute, window, 0)

    /** A day counts as "logged" for averages when anything for this metric (or any food, for macros) exists. */
    fun logged(t: DayTotals): Boolean = if (metric == NutrientMetric.WATER) t.waterMl > 0 else t.foodCount > 0 || t.kcal > 0

    val buckets: List<TrendBucket> = remember(totals, metric, range) {
        if (!range.weekly) totals.map { TrendBucket(LocalDate.parse(it.day), it.value(metric), if (logged(it)) 1 else 0, 1) }
        else totals.chunked(7).map { week ->
            val loggedDays = week.filter { logged(it) }
            TrendBucket(
                LocalDate.parse(week.first().day),
                if (loggedDays.isEmpty()) 0.0 else loggedDays.sumOf { it.value(metric) } / loggedDays.size,
                loggedDays.size, week.size,
            )
        }
    }
    val colors: List<Color> = buckets.map { b ->
        when {
            target <= 0 -> metricColor(metric)
            b.value <= 0 -> Palette.surfaceInset
            !range.weekly && b.start == today -> paceColor(NutritionPace.evaluate(metric, b.value, target, todayPace).status)
            else -> when (NutritionPace.dayMet(metric, b.value, target)) {
                true -> Palette.statusPositive
                false -> if (metric.kind == com.noop.nutrition.TargetKind.AIM && b.value > target * NutritionPace.OVER_FACTOR) Palette.statusWarning else Palette.statusCritical
                null -> metricColor(metric)
            }
        }
    }

    // Stats exclude today (unfinished) when judging targets, but include it in the average if logged.
    val loggedTotals = totals.filter { logged(it) }
    val avg = if (loggedTotals.isEmpty()) 0.0 else loggedTotals.sumOf { it.value(metric) } / loggedTotals.size
    val finished = totals.filter { it.day != today.toString() && logged(it) }
    val metDays = if (target > 0) finished.count { NutritionPace.dayMet(metric, it.value(metric), target) == true } else 0
    var streak = 0
    if (target > 0) {
        for (t in totals.filter { it.day != today.toString() }.reversed()) {
            if (NutritionPace.dayMet(metric, t.value(metric), target) == true) streak++ else break
        }
    }

    SegmentedPillControl(items = TrendRange.entries, selection = range, label = { it.label }, onSelect = { rangeName = it.name }, adaptsToAvailableWidth = true)
    Spacer(Modifier.height(10.dp))
    SegmentedPillControl(items = NutrientMetric.entries, selection = metric, label = { it.label }, onSelect = { metricName = it.name }, adaptsToAvailableWidth = true)
    Spacer(Modifier.height(14.dp))

    NoopCard(padding = 18.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f)) {
                    Overline(if (range.weekly) "${metric.label} · weekly average" else "${metric.label} · daily")
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(fmtValue(metric, avg), style = NoopType.number(30f, FontWeight.Bold), color = Palette.textPrimary)
                        Text("  ${metric.unit} avg / logged day", style = NoopType.caption, color = Palette.textSecondary)
                    }
                }
            }
            TargetBarChart(values = buckets.map { it.value }, colors = colors, target = target)
            Row {
                Text(labelFor(buckets.firstOrNull()?.start, range), style = NoopType.caption, color = Palette.textTertiary)
                Spacer(Modifier.weight(1f))
                if (buckets.size > 2) Text(labelFor(buckets[buckets.size / 2].start, range), style = NoopType.caption, color = Palette.textTertiary)
                Spacer(Modifier.weight(1f))
                Text(if (range.weekly) "this week" else "today", style = NoopType.caption, color = Palette.textTertiary)
            }
            if (target > 0) {
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Legend(Palette.statusPositive, "On target")
                    Legend(Palette.statusCritical, "Short")
                    if (metric.kind == com.noop.nutrition.TargetKind.AIM) Legend(Palette.statusWarning, "Over 110%")
                }
                Text("Dashed line: your target of ${fmtValue(metric, target)} ${metric.unit}", style = NoopType.caption, color = Palette.textTertiary)
            } else {
                Text("Set a ${metric.label.lowercase()} target on the Today tab to colour these bars green and red.", style = NoopType.caption, color = Palette.textTertiary)
            }
        }
    }
    Spacer(Modifier.height(14.dp))

    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        StatTile("Days on target", if (target > 0) "$metDays / ${finished.size}" else "—", Modifier.weight(1f))
        StatTile("Current streak", if (target > 0) "$streak d" else "—", Modifier.weight(1f))
        StatTile("Logged days", "${loggedTotals.size} / ${totals.size}", Modifier.weight(1f))
    }
    Spacer(Modifier.height(14.dp))

    // Macro split over the range.
    val foodDays = totals.filter { it.foodCount > 0 || it.kcal > 0 }
    NoopCard(padding = 18.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Overline("Average day (${range.label})")
            if (foodDays.isEmpty()) {
                EmptyLine("No food logged in this period yet.")
            } else {
                val n = foodDays.size.toDouble()
                val p = foodDays.sumOf { it.proteinG } / n
                val c = foodDays.sumOf { it.carbsG } / n
                val f = foodDays.sumOf { it.fatG } / n
                val kcalFromMacros = p * 4 + c * 4 + f * 9
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MacroDonut(p, c, f)
                    Spacer(Modifier.width(18.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            Triple(NutrientMetric.PROTEIN, p, p * 4),
                            Triple(NutrientMetric.CARBS, c, c * 4),
                            Triple(NutrientMetric.FAT, f, f * 9),
                        ).forEach { (m, g, k) ->
                            val pct = if (kcalFromMacros > 0) (k / kcalFromMacros * 100).roundToInt() else 0
                            Legend(metricColor(m), "${m.label} ${fmtNum(g)} g · $pct%")
                        }
                        Text("${(foodDays.sumOf { it.kcal } / n).roundToInt()} kcal a day", style = NoopType.caption, color = Palette.textSecondary)
                    }
                }
            }
        }
    }
    Spacer(Modifier.height(14.dp))

    // Every metric at a glance.
    NoopCard(padding = 18.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Overline("All metrics (${range.label})")
            NutrientMetric.entries.forEach { m ->
                val t = targets[m] ?: 0.0
                val days = totals.filter { if (m == NutrientMetric.WATER) it.waterMl > 0 else it.foodCount > 0 || it.kcal > 0 }
                val a = if (days.isEmpty()) 0.0 else days.sumOf { it.value(m) } / days.size
                val fin = days.filter { it.day != today.toString() }
                val met = if (t > 0) fin.count { NutritionPace.dayMet(m, it.value(m), t) == true } else 0
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(metricColor(m)))
                    Spacer(Modifier.width(8.dp))
                    Text(m.label, style = NoopType.body, color = Palette.textPrimary, modifier = Modifier.weight(1f))
                    Text("${fmtValue(m, a)} ${m.unit}", style = NoopType.bodyNumber, color = Palette.textPrimary)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        if (t > 0 && fin.isNotEmpty()) "${(met * 100.0 / fin.size).roundToInt()}% on target" else if (t > 0) "—" else "no target",
                        style = NoopType.caption, color = Palette.textTertiary, modifier = Modifier.width(92.dp),
                    )
                }
            }
        }
    }
}

private fun fmtValue(m: NutrientMetric, v: Double): String =
    if (m == NutrientMetric.WATER && v >= 1000) String.format(Locale.US, "%.1fk", v / 1000.0) else fmtNum(v)

private val SHORT_DATE = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())

private fun labelFor(d: LocalDate?, range: TrendRange): String {
    if (d == null) return ""
    return if (range == TrendRange.W1) d.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, Locale.getDefault())
    else d.format(SHORT_DATE)
}

@Composable
private fun Legend(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(6.dp))
        Text(text, style = NoopType.caption, color = Palette.textSecondary)
    }
}

@Composable
private fun StatTile(label: String, value: String, modifier: Modifier) {
    NoopCard(modifier = modifier, padding = 12.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(value, style = NoopType.tileValue, color = Palette.textPrimary)
            Text(label, style = NoopType.caption, color = Palette.textTertiary)
        }
    }
}
