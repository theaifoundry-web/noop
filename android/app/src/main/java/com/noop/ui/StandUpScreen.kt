package com.noop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.noop.analytics.StandUpTrend
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Fork: the morning stand-up check's own screen, opened from its Today card. Shows the latest result,
 * the trend by day, week or month, the recent checks one by one, and the button that runs a new check.
 */
@Composable
fun StandUpScreen(vm: AppViewModel) {
    val context = LocalContext.current
    val profile = remember { ProfileStore.from(context.applicationContext) }
    val age = profile.age
    val showDayCycleBackground = remember { NoopPrefs.showDayCycleBackground(context) }
    val skyBehindCards = remember { NoopPrefs.skyBehindCards(context) }
    var points by remember { mutableStateOf<List<StandUpTrend.Point>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    var running by remember { mutableStateOf(false) }
    var period by remember { mutableStateOf(StandUpTrend.Period.DAILY) }
    LaunchedEffect(reload) { points = loadStandUpPoints(vm); loaded = true }
    val zone = ZoneId.systemDefault()
    val buckets = remember(points, period) { StandUpTrend.buckets(points, period, zone) }

    ScreenScaffold(
        title = "Stand-up check",
        subtitle = "How much your heart rate rises when you stand up, and how that changes over time.",
        topBackground = screenBackdropSlot(showDayCycleBackground, skyBehindCards),
        fullBleedBackground = screenBackdropFullBleed(showDayCycleBackground, skyBehindCards),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            val last = points.lastOrNull()
            NoopCard(padding = 18.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Overline("Latest")
                    if (last != null) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text("+${last.rise.roundToInt()} bpm", style = NoopType.number(34f), color = standUpColor(last.rise, age))
                            Spacer(Modifier.width(8.dp))
                            Text("stays up on standing", style = NoopType.subhead, color = Palette.textSecondary,
                                modifier = Modifier.padding(bottom = 5.dp))
                        }
                        Text(
                            listOfNotNull(
                                standUpBandLabel(last.rise, age),
                                last.peak?.let { "first-minute peak +${it.roundToInt()}" },
                                last.lyingHr?.let { "lying ${it.roundToInt()} bpm" },
                                standUpDayLabel(last.takenAt),
                            ).joinToString(" · "),
                            style = NoopType.caption, color = Palette.textTertiary,
                        )
                    } else if (loaded) {
                        Text("No checks saved yet. Run one tomorrow morning, right after waking, and the trend builds from there.",
                            style = NoopType.subhead, color = Palette.textSecondary)
                    }
                    PrimaryActionButton("Start the stand-up check", Icons.Filled.AccessibilityNew) { running = true }
                    Text("Best done right after waking, before coffee and before a big drink, with the band on and connected.",
                        style = NoopType.caption, color = Palette.textTertiary)
                }
            }

            NoopCard(padding = 18.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Overline("Trend")
                    SegmentedPillControl(
                        items = StandUpTrend.Period.entries.toList(),
                        selection = period,
                        label = { it.label },
                        onSelect = { period = it },
                        adaptsToAvailableWidth = true,
                    )
                    if (buckets.size >= 2) {
                        TrendLines(
                            series = listOf(
                                TrendSeries("Stays up by", buckets.map { it.meanRise }, Palette.accent),
                                TrendSeries("First-minute peak", buckets.map { it.meanPeak }, Palette.statusWarning, dashed = true),
                            ),
                            xLabels = buckets.map { it.label },
                            reference = 30.0, referenceLabel = "30 bpm mark (dashed line)",
                            height = 160.dp,
                        )
                        val all = buckets.map { it.meanRise }
                        Row(Modifier.fillMaxWidth()) {
                            StandUpStat("Average", "+${all.average().roundToInt()}", Modifier.weight(1f))
                            StandUpStat("Highest", "+${buckets.maxOf { it.maxRise }.roundToInt()}", Modifier.weight(1f))
                            StandUpStat("Checks", "${buckets.sumOf { it.count }}", Modifier.weight(1f))
                        }
                        StandUpTrend.change(buckets)?.let { d ->
                            val unit = when (period) {
                                StandUpTrend.Period.DAILY -> "check day"
                                StandUpTrend.Period.WEEKLY -> "week"
                                StandUpTrend.Period.MONTHLY -> "month"
                            }
                            val text = when {
                                abs(d) < 2 -> "About the same as the previous $unit."
                                d > 0 -> "Up ${d.roundToInt()} bpm on the previous $unit. A rise that keeps growing is worth showing your doctor."
                                else -> "Down ${(-d).roundToInt()} bpm on the previous $unit."
                            }
                            Text(text, style = NoopType.subhead, color = Palette.textSecondary)
                        }
                        if (period != StandUpTrend.Period.DAILY) {
                            Text("Each point is the average of the checks in that ${if (period == StandUpTrend.Period.WEEKLY) "week" else "month"}.",
                                style = NoopType.caption, color = Palette.textTertiary)
                        }
                    } else if (loaded) {
                        Text(
                            if (points.isEmpty()) "The trend appears after your second check."
                            else "One ${period.label.lowercase()} point so far. The line appears once there are two.",
                            style = NoopType.subhead, color = Palette.textSecondary,
                        )
                    }
                }
            }

            if (points.isNotEmpty()) {
                NoopCard(padding = 18.dp) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Overline("Recent checks")
                        points.takeLast(10).asReversed().forEach { p ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(standUpDayLabel(p.takenAt), style = NoopType.subhead, color = Palette.textPrimary,
                                    modifier = Modifier.weight(1f))
                                p.peak?.let {
                                    Text("peak +${it.roundToInt()}", style = NoopType.caption, color = Palette.textTertiary,
                                        modifier = Modifier.padding(end = 10.dp))
                                }
                                Text("+${p.rise.roundToInt()} bpm", style = NoopType.headline, color = standUpColor(p.rise, age))
                            }
                        }
                    }
                }
            }

            NoopCard(padding = 18.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Overline("How to read it")
                    Text("Heart rate normally jumps for 10 to 20 seconds after you stand, then settles 10 to 20 bpm above lying. " +
                        "\"Stays up by\" is that settled rise. A rise that stays 30 bpm or more above lying (40 for ages 12 to 19) " +
                        "is the mark doctors use when they look at POTS. One reading isn't a diagnosis; the trend over several " +
                        "mornings is what's worth showing your doctor.",
                        style = NoopType.subhead, color = Palette.textSecondary)
                    Text("General guidance, not a diagnosis.", style = NoopType.caption, color = Palette.textTertiary)
                }
            }
        }
    }
    if (running) {
        StandUpTestDialog(vm, age, onClose = { running = false; reload++ })
    }
}

@Composable
private fun StandUpStat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(value, style = NoopType.number(22f), color = Palette.textPrimary)
        Text(label, style = NoopType.caption, color = Palette.textTertiary)
    }
}
