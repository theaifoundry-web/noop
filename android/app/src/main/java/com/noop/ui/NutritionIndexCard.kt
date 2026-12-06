package com.noop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.noop.nutrition.NutritionIndex
import com.noop.nutrition.NutritionIndexLoader
import com.noop.nutrition.NutritionStore
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Fork: the Nutrition Index card at the top of Nutrition → Today. Shows the rolling 7-day score (ending today)
 * and opens [NutritionIndexBreakdown] on tap, which lists every part and what it scored.
 */
@Composable
internal fun NutritionIndexCard(viewModel: AppViewModel) {
    val context = LocalContext.current
    val changes by NutritionStore.changes.collectAsStateWithLifecycle()
    var result by remember { mutableStateOf<NutritionIndex.Result?>(null) }
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(changes) {
        result = runCatching {
            NutritionIndexLoader.load(context.applicationContext, viewModel.repo, LocalDate.now(NutritionStore.zone()))
        }.getOrNull()
    }
    val r = result
    NoopCard(padding = 18.dp, modifier = Modifier.clickable(onClickLabel = "See what made your Nutrition Index") { open = true }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val idx = r?.index
            Box(contentAlignment = Alignment.Center) {
                GlowRing(
                    fraction = ((idx ?: 0.0) / 100.0).toFloat(),
                    value = idx ?: 0.0,
                    color = nutritionIndexColor(idx),
                    diameter = 64.dp,
                    lineWidth = 6.dp,
                    showsLabel = idx != null,
                    format = { it.roundToInt().toString() },
                )
                if (idx == null) Text("–", style = NoopType.headline, color = Palette.textTertiary)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Overline("Nutrition Index · 7 days")
                Text(
                    when {
                        r == null -> "Working it out…"
                        idx == null -> "Log meals on ${r.daysNeeded} more day${if (r.daysNeeded == 1) "" else "s"} to get a score"
                        else -> NutritionIndex.band(idx)
                    },
                    style = NoopType.headline, color = Palette.textPrimary,
                )
                Text(
                    if (r == null) "" else "${r.loggedDays} of 7 days logged. Tap to see what made it.",
                    style = NoopType.caption, color = Palette.textTertiary,
                )
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Palette.textTertiary)
        }
    }
    if (open && r != null) NutritionIndexBreakdown(result = r, onClose = { open = false })
}

internal fun nutritionIndexColor(index: Double?): Color =
    if (index == null) Palette.textTertiary else Palette.recoveryColor(index)

private val RANGE_FMT = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())

/** Fork: the full breakdown of one Nutrition Index. */
@Composable
internal fun NutritionIndexBreakdown(result: NutritionIndex.Result, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize(), color = Palette.surfaceBase) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = Metrics.screenPadding, vertical = Metrics.gap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("What made your Nutrition Index", style = NoopType.headline, color = Palette.textPrimary, modifier = Modifier.weight(1f))
                    IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "Close", tint = Palette.textSecondary) }
                }
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                        .padding(horizontal = Metrics.screenPadding).padding(bottom = Metrics.sectionGap),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    val range = runCatching {
                        "${LocalDate.parse(result.fromDay).format(RANGE_FMT)} to ${LocalDate.parse(result.toDay).format(RANGE_FMT)}"
                    }.getOrDefault("")
                    NoopCard(padding = 18.dp) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val idx = result.index
                            GlowRing(
                                fraction = ((idx ?: 0.0) / 100.0).toFloat(), value = idx ?: 0.0,
                                color = nutritionIndexColor(idx), diameter = 88.dp, lineWidth = 9.dp,
                                showsLabel = idx != null, format = { it.roundToInt().toString() },
                            )
                            Spacer(Modifier.width(16.dp))
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(idx?.let { NutritionIndex.band(it) } ?: "Not enough logged yet", style = NoopType.title2, color = Palette.textPrimary)
                                Text(range, style = NoopType.subhead, color = Palette.textSecondary)
                                Text(
                                    "${result.loggedDays} of 7 days logged, ${result.fullDays} fully (half your calorie target or more).",
                                    style = NoopType.caption, color = Palette.textTertiary,
                                )
                            }
                        }
                    }
                    // Day strip: which of the 7 days counted.
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        result.days.forEach { (day, logged, full) ->
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Box(
                                    Modifier.size(14.dp).clip(CircleShape).background(
                                        when {
                                            full -> Palette.statusPositive
                                            logged -> Palette.statusWarning
                                            else -> Palette.surfaceInset
                                        },
                                    ),
                                )
                                Text(
                                    runCatching { LocalDate.parse(day).dayOfWeek.getDisplayName(java.time.format.TextStyle.NARROW, Locale.getDefault()) }.getOrDefault(""),
                                    style = NoopType.caption, color = Palette.textTertiary,
                                )
                            }
                        }
                    }
                    Text("Green: fully logged. Amber: some meals logged. Grey: nothing logged.", style = NoopType.caption, color = Palette.textTertiary)

                    Overline("What it's made of")
                    result.parts.forEach { p -> PartRow(p) }

                    Text(
                        "Fibre and whole foods count most, then protein, calories on target, water and fat balance. A part " +
                            "with nothing to score is left out and the others share its weight. Whole and processed foods " +
                            "are recognised from the food names, so plain names (\"lentil dal\", \"apple\", \"fries\") help. " +
                            "Calories, protein and water only use fully logged days. This index also feeds your Fitness Age " +
                            "(50 is neutral). A wellness read of what you logged, not dietary advice.",
                        style = NoopType.caption, color = Palette.textTertiary,
                    )
                }
            }
        }
    }
}

@Composable
private fun PartRow(p: NutritionIndex.PartResult) {
    val s = p.score
    NoopCard(padding = 14.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(p.part.label, style = NoopType.body, color = Palette.textPrimary, modifier = Modifier.weight(1f))
                Text(
                    if (s == null) "not counted" else "${p.points.roundToInt()} / ${p.maxPoints.roundToInt()} pts",
                    style = NoopType.subhead,
                    color = if (s == null) Palette.textTertiary else nutritionIndexColor(s),
                )
            }
            Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(Palette.surfaceInset)) {
                if (s != null) {
                    Box(
                        Modifier.fillMaxWidth((s / 100.0).toFloat().coerceIn(0.02f, 1f)).height(6.dp)
                            .clip(RoundedCornerShape(3.dp)).background(nutritionIndexColor(s)),
                    )
                }
            }
            Text("${p.valueText} · target ${p.targetText}", style = NoopType.caption, color = Palette.textSecondary)
            p.tip?.let { Text(it, style = NoopType.caption, color = Palette.textTertiary) }
        }
    }
}
