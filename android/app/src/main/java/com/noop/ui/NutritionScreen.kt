package com.noop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LocalDrink
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.noop.nutrition.DayTotals
import com.noop.nutrition.FoodEntry
import com.noop.nutrition.Meal
import com.noop.nutrition.NutrientMetric
import com.noop.nutrition.NutritionPace
import com.noop.nutrition.NutritionStore
import com.noop.nutrition.WaterEntry
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** Tabs of the Nutrition screen. */
internal enum class NutritionTab(val label: String) { TODAY("Today"), TRENDS("Trends"), FASTING("Fasting"), CAFFEINE("Caffeine") }

/**
 * Nutrition, water and caffeine — one screen with four tabs:
 *  - Today: water + macros against targets with live pace colours, the day's meals and drinks.
 *  - Coach: the photo food coach (Claude, the user's own Anthropic key).
 *  - Trends: weeks-to-a-year charts of every metric against its target.
 *  - Caffeine: the caffeine window built from sleep + wake times.
 */
@Composable
fun NutritionScreen(viewModel: AppViewModel, initialTab: String? = null, onOpenCoach: (camera: Boolean) -> Unit = {}) {
    val context = LocalContext.current
    var tabName by rememberSaveable { mutableStateOf(initialTab ?: NutritionTab.TODAY.name) }
    val tab = NutritionTab.entries.firstOrNull { it.name == tabName } ?: NutritionTab.TODAY
    var showSettings by remember { mutableStateOf(false) }

    // The Today hydration card elsewhere in the app reads the same water totals; switch it on once so
    // water logged here also shows on the Today dashboard.
    LaunchedEffect(Unit) {
        val p = context.getSharedPreferences("noop_nutrition_prefs", android.content.Context.MODE_PRIVATE)
        if (!p.getBoolean("hydration_card_enabled_once", false)) {
            NoopPrefs.setHydrationTracking(context, true)
            p.edit().putBoolean("hydration_card_enabled_once", true).apply()
        }
    }

    val showDayCycleBackground = remember { NoopPrefs.showDayCycleBackground(context) }
    val skyBehindCards = remember { NoopPrefs.skyBehindCards(context) }

    if (showSettings) NutritionSettingsDialog(onDismiss = { showSettings = false })

    ScreenScaffold(
        title = "Nutrition",
        subtitle = "Food, water, fasting and caffeine. Stored on this phone.",
        trailing = {
            IconButton(onClick = { showSettings = true }) {
                Icon(Icons.Filled.Settings, contentDescription = "Nutrition settings", tint = Palette.textSecondary)
            }
        },
        topBackground = screenBackdropSlot(showDayCycleBackground, skyBehindCards),
        fullBleedBackground = screenBackdropFullBleed(showDayCycleBackground, skyBehindCards),
    ) {
        SegmentedPillControl(
            items = NutritionTab.entries,
            selection = tab,
            label = { it.label },
            onSelect = { tabName = it.name },
            adaptsToAvailableWidth = true,
        )
        Spacer(Modifier.height(16.dp))
        when (tab) {
            NutritionTab.TODAY -> NutritionTodayTab(
                viewModel = viewModel,
                // Fork: one coach for everything now lives on the Coach tab.
                onSnapMeal = { onOpenCoach(true) },
                onOpenCoach = { onOpenCoach(false) },
                onOpenSettings = { showSettings = true },
            )
            NutritionTab.TRENDS -> NutritionTrendsTab(viewModel = viewModel)
            NutritionTab.FASTING -> FastingTab()
            NutritionTab.CAFFEINE -> CaffeineWindowTab(viewModel = viewModel, onOpenSettings = { showSettings = true })
        }
        Spacer(Modifier.height(24.dp))
    }
}

// ============================================================================ TODAY

private val DAY_FMT = DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault())
internal val CLOCK_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())

internal fun clockOf(ts: Long): String = Instant.ofEpochSecond(ts).atZone(NutritionStore.zone()).toLocalTime().format(CLOCK_FMT)

internal fun fmtNum(v: Double): String = if (v >= 10 || v == 0.0) v.roundToInt().toString() else String.format(Locale.US, "%.1f", v)

internal fun fmtLitres(ml: Double): String = String.format(Locale.US, "%.2f", ml / 1000.0).trimEnd('0').trimEnd('.') + " L"

/** Re-reads every minute so pace colours move with the clock. */
@Composable
internal fun rememberMinuteTick(): Long {
    var tick by remember { mutableLongStateOf(System.currentTimeMillis() / 60_000L) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000L)
            tick = System.currentTimeMillis() / 60_000L
        }
    }
    return tick
}

@Composable
private fun NutritionTodayTab(
    viewModel: AppViewModel,
    onSnapMeal: () -> Unit,
    onOpenCoach: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val changes by NutritionStore.changes.collectAsStateWithLifecycle()
    val tick = rememberMinuteTick()

    var dayOffset by rememberSaveable { mutableIntStateOf(0) }
    val today = LocalDate.now(NutritionStore.zone())
    val day = today.plusDays(dayOffset.toLong())
    val dayKey = day.toString()

    var totals by remember { mutableStateOf(DayTotals(dayKey)) }
    var food by remember { mutableStateOf<List<FoodEntry>>(emptyList()) }
    var water by remember { mutableStateOf<List<WaterEntry>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    LaunchedEffect(changes, dayKey, tick) {
        totals = runCatching { NutritionStore.dayTotals(context, viewModel.repo, dayKey, dayKey).first() }.getOrDefault(DayTotals(dayKey))
        food = runCatching { NutritionStore.foodBetween(context, dayKey, dayKey) }.getOrDefault(emptyList())
        water = runCatching { NutritionStore.waterBetween(context, dayKey, dayKey) }.getOrDefault(emptyList())
        loaded = true
    }

    val window = remember(changes) { NutritionStore.paceWindow(context) }
    val nowMinute = remember(tick) { LocalTime.now(NutritionStore.zone()).let { it.hour * 60 + it.minute } }
    val pace = NutritionPace.elapsedFraction(nowMinute, window, dayOffset)
    val targets = remember(changes) { NutrientMetric.entries.associateWith { NutritionStore.target(context, it) } }

    // Undo banner for the last deletion.
    var undoLabel by remember { mutableStateOf<String?>(null) }
    var undoAction by remember { mutableStateOf<(suspend () -> Unit)?>(null) }
    var editing by remember { mutableStateOf<FoodEntry?>(null) }
    var addingManual by remember { mutableStateOf(false) }
    var customWater by remember { mutableStateOf(false) }
    var editTarget by remember { mutableStateOf<NutrientMetric?>(null) }

    /** Timestamp for something added while looking at [day]: now for today, 20:00 for a past day. */
    fun tsForViewedDay(): Long? =
        if (dayOffset == 0) null else day.atTime(20, 0).atZone(NutritionStore.zone()).toEpochSecond()

    fun addWater(ml: Int) {
        scope.launch { NutritionStore.addWater(context, viewModel.repo, ml, tsForViewedDay()) }
    }

    // ---- day navigator
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { if (dayOffset > -365) dayOffset-- }) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Previous day", tint = Palette.textSecondary)
        }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                when (dayOffset) { 0 -> "Today"; -1 -> "Yesterday"; else -> day.format(DAY_FMT) },
                style = NoopType.headline, color = Palette.textPrimary,
            )
            if (dayOffset != 0) {
                Text("Back to today", style = NoopType.caption, color = Palette.accent, modifier = Modifier.clickable { dayOffset = 0 })
            } else {
                Text(day.format(DAY_FMT), style = NoopType.caption, color = Palette.textTertiary)
            }
        }
        IconButton(onClick = { if (dayOffset < 0) dayOffset++ }, enabled = dayOffset < 0) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Next day",
                tint = if (dayOffset < 0) Palette.textSecondary else Palette.textTertiary.copy(alpha = 0.4f))
        }
    }
    Spacer(Modifier.height(8.dp))

    if (undoLabel != null) {
        NoopCard(padding = 12.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(undoLabel!!, style = NoopType.subhead, color = Palette.textPrimary, modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    val a = undoAction
                    undoLabel = null; undoAction = null
                    if (a != null) scope.launch { a() }
                }) { Text("Undo", color = Palette.accent) }
                TextButton(onClick = { undoLabel = null; undoAction = null }) { Text("Dismiss", color = Palette.textTertiary) }
            }
        }
        Spacer(Modifier.height(12.dp))
    }

    // ---- Fork: Nutrition Index (rolling 7 days ending today). Tap for the breakdown.
    if (dayOffset == 0) {
        NutritionIndexCard(viewModel = viewModel)
        Spacer(Modifier.height(12.dp))
    }

    // ---- WATER
    val waterTarget = targets[NutrientMetric.WATER] ?: 0.0
    val waterRes = NutritionPace.evaluate(NutrientMetric.WATER, totals.waterMl, waterTarget, pace)
    val waterCol = paceColor(waterRes.status)
    NoopCard(padding = 18.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.WaterDrop, contentDescription = null, tint = metricColor(NutrientMetric.WATER), modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Overline("Water", modifier = Modifier.weight(1f))
                Text(
                    if (waterTarget > 0) "Target ${fmtLitres(waterTarget)}" else "Set target",
                    style = NoopType.caption, color = Palette.accent,
                    modifier = Modifier.clickable { editTarget = NutrientMetric.WATER },
                )
            }
            Row(verticalAlignment = Alignment.Bottom) {
                Text(fmtLitres(totals.waterMl), style = NoopType.number(34f, FontWeight.Bold), color = Palette.textPrimary)
                if (waterTarget > 0) {
                    Text("  of ${fmtLitres(waterTarget)}", style = NoopType.subhead, color = Palette.textSecondary, modifier = Modifier.padding(bottom = 6.dp))
                }
            }
            PaceBar(progress = waterRes.progress, paceFraction = pace, color = waterCol, showPaceTick = dayOffset == 0)
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusChip(NutritionPace.headline(NutrientMetric.WATER, waterRes, totals.waterMl, waterTarget), waterCol)
                Spacer(Modifier.weight(1f))
                if (dayOffset == 0 && waterTarget > 0 && pace in 0.0..1.0) {
                    Text("By now: ${fmtLitres(waterRes.expected)}", style = NoopType.caption, color = Palette.textTertiary)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                WaterTile("Cup", "250 ml", Icons.Filled.LocalDrink, Modifier.weight(1f)) { addWater(250) }
                WaterTile("½ bottle", "500 ml", Icons.Filled.LocalDrink, Modifier.weight(1f)) { addWater(500) }
                WaterTile("Bottle", "1 L", Icons.Filled.LocalDrink, Modifier.weight(1f)) { addWater(1000) }
                WaterTile("Custom", "any ml", Icons.Filled.Add, Modifier.weight(1f)) { customWater = true }
            }
            if (dayOffset != 0) {
                Text("Adding to ${day.format(DAY_FMT)}", style = NoopType.caption, color = Palette.statusWarning)
            }
            if (water.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    water.sortedByDescending { it.ts }.forEach { w ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text(clockOf(w.ts), style = NoopType.captionNumber, color = Palette.textTertiary, modifier = Modifier.width(52.dp))
                            Text("${w.ml} ml", style = NoopType.bodyNumber, color = Palette.textPrimary, modifier = Modifier.weight(1f))
                            IconButton(onClick = {
                                scope.launch {
                                    val removed = NutritionStore.deleteWater(context, viewModel.repo, w.id)
                                    if (removed != null) {
                                        undoLabel = "Removed ${removed.ml} ml water"
                                        undoAction = { NutritionStore.restoreWater(context, viewModel.repo, removed) }
                                    }
                                }
                            }) { Icon(Icons.Filled.Delete, contentDescription = "Delete ${w.ml} ml", tint = Palette.textTertiary, modifier = Modifier.size(18.dp)) }
                        }
                    }
                }
            }
            val other = totals.waterMl - water.sumOf { it.ml }
            if (other >= 1.0) {
                Text("Includes ${other.roundToInt()} ml logged elsewhere (Hydration screen or Health Connect).", style = NoopType.caption, color = Palette.textTertiary)
            }
        }
    }
    Spacer(Modifier.height(14.dp))

    // ---- NUTRITION
    NoopCard(padding = 18.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Overline("Nutrition")
                Spacer(Modifier.weight(1f))
                Text(
                    "Edit calorie target", style = NoopType.caption, color = Palette.accent,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp))
                        .clickable { editTarget = NutrientMetric.CALORIES }.padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }
            val kcalT = targets[NutrientMetric.CALORIES] ?: 0.0
            val kcalRes = NutritionPace.evaluate(NutrientMetric.CALORIES, totals.kcal, kcalT, pace)
            Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.clickable { editTarget = NutrientMetric.CALORIES }) {
                Text(totals.kcal.roundToInt().toString(), style = NoopType.number(34f, FontWeight.Bold), color = Palette.textPrimary)
                Text(if (kcalT > 0) "  of ${kcalT.roundToInt()} kcal" else "  kcal", style = NoopType.subhead, color = Palette.textSecondary, modifier = Modifier.padding(bottom = 6.dp))
                Spacer(Modifier.weight(1f))
                if (kcalT > 0 && totals.kcal < kcalT) {
                    Text("${(kcalT - totals.kcal).roundToInt()} left", style = NoopType.subhead, color = Palette.textSecondary, modifier = Modifier.padding(bottom = 6.dp))
                }
            }
            PaceBar(progress = kcalRes.progress, paceFraction = pace, color = paceColor(kcalRes.status), showPaceTick = dayOffset == 0 && kcalT > 0)
            StatusChip(NutritionPace.headline(NutrientMetric.CALORIES, kcalRes, totals.kcal, kcalT), paceColor(kcalRes.status),
                modifier = Modifier.clickable { editTarget = NutrientMetric.CALORIES })
            listOf(NutrientMetric.PROTEIN, NutrientMetric.CARBS, NutrientMetric.FAT, NutrientMetric.FIBER).forEach { m ->
                val t = targets[m] ?: 0.0
                val v = totals.value(m)
                val res = NutritionPace.evaluate(m, v, t, pace)
                MacroRow(m, v, t, res, showTick = dayOffset == 0) { editTarget = m }
            }
        }
    }
    Spacer(Modifier.height(14.dp))

    // ---- THROUGH THE DAY chart
    var chartMetricName by rememberSaveable { mutableStateOf(NutrientMetric.WATER.name) }
    val chartMetric = NutrientMetric.valueOf(chartMetricName)
    NoopCard(padding = 18.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Overline("Through the day")
            SegmentedPillControl(
                items = listOf(NutrientMetric.WATER, NutrientMetric.CALORIES, NutrientMetric.PROTEIN),
                selection = chartMetric,
                label = { it.label },
                onSelect = { chartMetricName = it.name },
                adaptsToAvailableWidth = true,
            )
            val zone = NutritionStore.zone()
            val start = day.atStartOfDay(zone).toEpochSecond() + window.startMinute * 60L
            val end = day.atStartOfDay(zone).toEpochSecond() + window.endMinute * 60L
            val cumulative: List<Pair<Long, Double>> = remember(food, water, chartMetric) {
                var acc = 0.0
                when (chartMetric) {
                    NutrientMetric.WATER -> water.sortedBy { it.ts }.map { acc += it.ml; it.ts to acc }
                    else -> food.sortedBy { it.ts }.map { e ->
                        acc += when (chartMetric) { NutrientMetric.PROTEIN -> e.proteinG; else -> e.kcal }
                        e.ts to acc
                    }
                }
            }
            val t = targets[chartMetric] ?: 0.0
            val consumedNow = cumulative.lastOrNull()?.second ?: 0.0
            val res = NutritionPace.evaluate(chartMetric, consumedNow, t, pace)
            IntradayPaceChart(
                points = cumulative.map { (ts, v) -> ts.coerceIn(start, end) to v },
                startSec = start, endSec = end, target = t,
                nowSec = if (dayOffset == 0) System.currentTimeMillis() / 1000L else null,
                lineColor = if (t > 0) paceColor(res.status) else metricColor(chartMetric),
            )
            Row {
                Text(window.startMinute.toClock(), style = NoopType.caption, color = Palette.textTertiary)
                Spacer(Modifier.weight(1f))
                Text("Dashed line = steady pace to your target", style = NoopType.caption, color = Palette.textTertiary)
                Spacer(Modifier.weight(1f))
                Text(window.endMinute.toClock(), style = NoopType.caption, color = Palette.textTertiary)
            }
        }
    }
    Spacer(Modifier.height(14.dp))

    // ---- MEALS
    NoopCard(padding = 18.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Overline("Meals")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                NoopButton(text = "Snap a meal", leadingIcon = Icons.Filled.CameraAlt, modifier = Modifier.weight(1f)) {
                    if (NutritionStore.anthropicKey(context) == null) onOpenSettings() else onSnapMeal()
                }
                NoopButton(text = "Add manually", leadingIcon = Icons.Filled.Edit, kind = NoopButtonKind.Secondary, modifier = Modifier.weight(1f)) {
                    addingManual = true
                }
            }
            if (loaded && food.isEmpty()) {
                EmptyLine(if (dayOffset == 0) "Nothing logged yet. Snap a photo of your meal and the coach will work out the calories and macros." else "Nothing logged on this day.")
            }
            Meal.entries.forEach { meal ->
                val items = food.filter { it.meal == meal }
                if (items.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row {
                            Text(meal.label, style = NoopType.headline, color = Palette.textPrimary, modifier = Modifier.weight(1f))
                            Text("${items.sumOf { it.kcal }.roundToInt()} kcal", style = NoopType.subhead, color = Palette.textSecondary)
                        }
                        items.forEach { e ->
                            FoodRow(e, onClick = { editing = e }, onDelete = {
                                scope.launch {
                                    val removed = NutritionStore.deleteFood(context, viewModel.repo, e.id)
                                    if (removed != null) {
                                        undoLabel = "Deleted ${removed.name}"
                                        undoAction = { NutritionStore.restoreFood(context, viewModel.repo, removed) }
                                    }
                                }
                            })
                        }
                    }
                }
            }
            if (food.isNotEmpty()) {
                Text(
                    "Tap an item to fix it, or ask the coach (\"change the rice to half a cup\").",
                    style = NoopType.caption, color = Palette.textTertiary,
                    modifier = Modifier.clickable { onOpenCoach() },
                )
            }
        }
    }

    // ---- dialogs
    if (customWater) {
        NumberEntryDialog(
            title = "Add water", message = "How much did you drink?", initial = "", unit = "ml",
            min = 1.0, max = NutritionStore.MAX_WATER_ML.toDouble(),
            onDismiss = { customWater = false },
            onConfirm = { customWater = false; addWater(it.roundToInt()) },
        )
    }
    if (editTarget == NutrientMetric.CALORIES) {
        CalorieTargetDialog(current = targets[NutrientMetric.CALORIES] ?: 0.0, onDismiss = { editTarget = null })
    }
    editTarget?.takeIf { it != NutrientMetric.CALORIES }?.let { m ->
        val cur = targets[m] ?: 0.0
        NumberEntryDialog(
            title = "${m.label} target",
            message = when (m.kind) {
                com.noop.nutrition.TargetKind.MINIMUM -> "Daily minimum. You'll see red when you fall behind the steady pace towards it. Enter 0 to turn it off."
                com.noop.nutrition.TargetKind.AIM -> "Daily amount to aim for. Red when you're behind pace, amber when you go more than 10% over. Enter 0 to turn it off."
            },
            initial = if (cur > 0) cur.roundToInt().toString() else "",
            unit = m.unit, min = 0.0, max = if (m == NutrientMetric.WATER) 8000.0 else if (m == NutrientMetric.CALORIES) 8000.0 else 600.0,
            onDismiss = { editTarget = null },
            onConfirm = { NutritionStore.setTarget(context, m, it); editTarget = null },
        )
    }
    if (addingManual || editing != null) {
        FoodEditDialog(
            entry = editing,
            defaultTs = tsForViewedDay(),
            onDismiss = { addingManual = false; editing = null },
            onSave = { draft, existing ->
                scope.launch {
                    if (existing == null) NutritionStore.addFood(context, viewModel.repo, draft)
                    else NutritionStore.updateFood(context, viewModel.repo, existing.copy(
                        name = draft.name, portion = draft.portion, kcal = draft.kcal, proteinG = draft.proteinG,
                        carbsG = draft.carbsG, fatG = draft.fatG, fiberG = draft.fiberG,
                        meal = draft.meal ?: existing.meal, ts = draft.ts ?: existing.ts,
                    ))
                }
                addingManual = false; editing = null
            },
            onDelete = { existing ->
                scope.launch {
                    val removed = NutritionStore.deleteFood(context, viewModel.repo, existing.id)
                    if (removed != null) {
                        undoLabel = "Deleted ${removed.name}"
                        undoAction = { NutritionStore.restoreFood(context, viewModel.repo, removed) }
                    }
                }
                editing = null
            },
        )
    }
}

internal fun Int.toClock(): String {
    val m = ((this % 1440) + 1440) % 1440
    return String.format(Locale.US, "%02d:%02d", m / 60, m % 60)
}

@Composable
private fun WaterTile(title: String, sub: String, icon: ImageVector, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(metricColor(NutrientMetric.WATER).copy(alpha = 0.12f))
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Icon(icon, contentDescription = null, tint = metricColor(NutrientMetric.WATER), modifier = Modifier.size(20.dp))
        Text(title, style = NoopType.caption, color = Palette.textPrimary, maxLines = 1)
        Text(sub, style = NoopType.footnote, color = Palette.textTertiary, maxLines = 1)
    }
}

@Composable
private fun MacroRow(m: NutrientMetric, v: Double, t: Double, res: NutritionPace.Result, showTick: Boolean, onTarget: () -> Unit) {
    val col = if (t > 0) paceColor(res.status) else metricColor(m)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(m.label, style = NoopType.body, color = Palette.textPrimary, modifier = Modifier.weight(1f))
            Text(
                if (t > 0) "${fmtNum(v)} / ${t.roundToInt()} ${m.unit}" else "${fmtNum(v)} ${m.unit}",
                style = NoopType.bodyNumber, color = Palette.textPrimary,
            )
        }
        PaceBar(progress = if (t > 0) res.progress else 0.0, paceFraction = res.paceFraction, color = col, height = 7.dp, showPaceTick = showTick && t > 0)
        Row {
            Text(
                if (t > 0) NutritionPace.headline(m, res, v, t) else "No target",
                style = NoopType.caption, color = if (t > 0) col else Palette.textTertiary, modifier = Modifier.weight(1f),
            )
            Text(if (t > 0) "Edit target" else "Set target", style = NoopType.caption, color = Palette.accent, modifier = Modifier.clickable(onClick = onTarget))
        }
    }
}

@Composable
private fun FoodRow(e: FoodEntry, onClick: () -> Unit, onDelete: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(e.name, style = NoopType.body, color = Palette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(clockOf(e.ts), e.portion.takeIf { it.isNotBlank() },
                    "P ${fmtNum(e.proteinG)} · C ${fmtNum(e.carbsG)} · F ${fmtNum(e.fatG)}").joinToString(" · "),
                style = NoopType.caption, color = Palette.textTertiary, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        Text("${e.kcal.roundToInt()}", style = NoopType.bodyNumber, color = Palette.textPrimary)
        Text(" kcal", style = NoopType.caption, color = Palette.textTertiary)
        IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, contentDescription = "Delete ${e.name}", tint = Palette.textTertiary, modifier = Modifier.size(18.dp)) }
    }
}

/** Add or edit a food entry by hand. */
@Composable
private fun FoodEditDialog(
    entry: FoodEntry?,
    defaultTs: Long?,
    onDismiss: () -> Unit,
    onSave: (NutritionStore.FoodDraft, FoodEntry?) -> Unit,
    onDelete: (FoodEntry) -> Unit,
) {
    val zone = NutritionStore.zone()
    val baseTs = entry?.ts ?: defaultTs ?: (System.currentTimeMillis() / 1000L)
    val baseDate = Instant.ofEpochSecond(baseTs).atZone(zone).toLocalDate()
    var name by remember { mutableStateOf(entry?.name ?: "") }
    var portion by remember { mutableStateOf(entry?.portion ?: "") }
    var kcal by remember { mutableStateOf(entry?.kcal?.let { fmtNum(it) } ?: "") }
    var protein by remember { mutableStateOf(entry?.proteinG?.let { fmtNum(it) } ?: "") }
    var carbs by remember { mutableStateOf(entry?.carbsG?.let { fmtNum(it) } ?: "") }
    var fat by remember { mutableStateOf(entry?.fatG?.let { fmtNum(it) } ?: "") }
    var fiber by remember { mutableStateOf(entry?.fiberG?.let { fmtNum(it) } ?: "") }
    var time by remember { mutableStateOf(clockOf(baseTs)) }
    var meal by remember { mutableStateOf(entry?.meal ?: Meal.forHour(Instant.ofEpochSecond(baseTs).atZone(zone).hour)) }

    fun num(s: String) = s.trim().replace(',', '.').toDoubleOrNull()
    val parsedTime = runCatching { LocalTime.parse(time.trim().padStart(5, '0')) }.getOrNull()
    val valid = name.isNotBlank() && num(kcal) != null && parsedTime != null &&
        listOf(protein, carbs, fat, fiber).all { it.isBlank() || num(it) != null }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.surfaceRaised,
        title = { Text(if (entry == null) "Add food" else "Edit food", style = NoopType.headline, color = Palette.textPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it.take(80) }, label = { Text("Food") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(portion, { portion = it.take(80) }, label = { Text("Portion (e.g. 1 bowl, 250 g)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumField("kcal", kcal, Modifier.weight(1f)) { kcal = it }
                    NumField("Protein g", protein, Modifier.weight(1f)) { protein = it }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumField("Carbs g", carbs, Modifier.weight(1f)) { carbs = it }
                    NumField("Fat g", fat, Modifier.weight(1f)) { fat = it }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumField("Fibre g", fiber, Modifier.weight(1f)) { fiber = it }
                    Spacer(Modifier.weight(1f))
                }
                OutlinedTextField(time, { s -> time = s.filter { it.isDigit() || it == ':' }.take(5) }, label = { Text("Time (HH:mm)") },
                    singleLine = true, isError = parsedTime == null, modifier = Modifier.fillMaxWidth())
                SegmentedPillControl(items = Meal.entries, selection = meal, label = { it.label }, onSelect = { meal = it }, adaptsToAvailableWidth = true)
                if (entry != null) {
                    TextButton(onClick = { onDelete(entry) }) { Text("Delete this entry", color = Palette.statusCritical) }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                val ts = parsedTime?.atDate(baseDate)?.atZone(zone)?.toEpochSecond()
                onSave(
                    NutritionStore.FoodDraft(
                        name = name, portion = portion, kcal = num(kcal) ?: 0.0, proteinG = num(protein) ?: 0.0,
                        carbsG = num(carbs) ?: 0.0, fatG = num(fat) ?: 0.0, fiberG = num(fiber) ?: 0.0,
                        meal = meal, ts = ts, confidence = "manual", source = entry?.source ?: "manual",
                    ),
                    entry,
                )
            }) { Text("Save", color = if (valid) Palette.accent else Palette.textTertiary) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = Palette.textSecondary) } },
    )
}

@Composable
private fun NumField(label: String, value: String, modifier: Modifier, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { s -> onChange(s.filter { it.isDigit() || it == '.' || it == ',' }.take(6)) },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier,
    )
}

// ============================================================================ SETTINGS

@Composable
internal fun NutritionSettingsDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var key by remember { mutableStateOf("") }
    val hasOwn = remember { NutritionStore.hasOwnKey(context) }
    val inheritedKey = remember { !hasOwn && NutritionStore.anthropicKey(context) != null }
    var model by remember { mutableStateOf(NutritionStore.coachModel(context)) }
    val window = remember { NutritionStore.paceWindow(context) }
    var wake by remember { mutableStateOf(window.startMinute.toClock()) }
    var sleep by remember { mutableStateOf(window.endMinute.toClock()) }
    var bed by remember { mutableStateOf(NutritionStore.usualBedMinute(context).toClock()) }
    var keyCleared by remember { mutableStateOf(false) }

    fun parseClock(s: String): Int? = runCatching { LocalTime.parse(s.trim().padStart(5, '0')) }.getOrNull()?.let { it.hour * 60 + it.minute }
    val wakeM = parseClock(wake)
    val sleepM = parseClock(sleep)
    val bedM = parseClock(bed)
    val windowOk = wakeM != null && sleepM != null && sleepM - wakeM >= 60
    val keyLooksOk = key.isBlank() || key.trim().startsWith("sk-ant-")

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.surfaceRaised,
        title = { Text("Nutrition settings", style = NoopType.headline, color = Palette.textPrimary) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.verticalScroll(rememberScrollState()),
            ) {
                Overline("Coach (Anthropic)")
                Text(
                    when {
                        hasOwn && !keyCleared -> "Your Anthropic API key is saved (encrypted on this phone). Paste a new one to replace it."
                        inheritedKey -> "Using the Anthropic key from AI Coach. You can paste a different one here."
                        else -> "Paste your Anthropic API key (starts with sk-ant-). Get one at console.anthropic.com. It's stored encrypted on this phone. Photos, your food log and the health numbers the coach needs are sent to Anthropic only when you use the coach."
                    },
                    style = NoopType.caption, color = Palette.textSecondary,
                )
                OutlinedTextField(
                    value = key, onValueChange = { key = it.trim() },
                    label = { Text("API key") }, singleLine = true,
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    isError = !keyLooksOk, modifier = Modifier.fillMaxWidth(),
                )
                if (!keyLooksOk) Text("Anthropic keys start with sk-ant-", style = NoopType.caption, color = Palette.statusCritical)
                if (hasOwn && !keyCleared) {
                    TextButton(onClick = { NutritionStore.saveAnthropicKey(context, ""); keyCleared = true }) {
                        Text("Remove saved key", color = Palette.statusCritical)
                    }
                }
                Text("Model", style = NoopType.subhead, color = Palette.textPrimary)
                com.noop.nutrition.NutritionCoach.MODELS.forEach { (id, label) ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { model = id }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        androidx.compose.material3.RadioButton(selected = model == id, onClick = { model = id })
                        Text(label, style = NoopType.body, color = Palette.textPrimary)
                    }
                }

                Spacer(Modifier.height(4.dp))
                Overline("Your day (for pace colours)")
                Text("Targets are spread evenly between these times. Before the start everything is green; by the end you should hit your targets.",
                    style = NoopType.caption, color = Palette.textSecondary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(wake, { s -> wake = s.filter { it.isDigit() || it == ':' }.take(5) }, label = { Text("Day starts") },
                        singleLine = true, isError = wakeM == null, modifier = Modifier.weight(1f))
                    OutlinedTextField(sleep, { s -> sleep = s.filter { it.isDigit() || it == ':' }.take(5) }, label = { Text("Day ends") },
                        singleLine = true, isError = sleepM == null || !windowOk, modifier = Modifier.weight(1f))
                }
                if (!windowOk) Text("The day must end at least an hour after it starts (same day).", style = NoopType.caption, color = Palette.statusCritical)

                Spacer(Modifier.height(4.dp))
                Overline("Caffeine")
                OutlinedTextField(bed, { s -> bed = s.filter { it.isDigit() || it == ':' }.take(5) },
                    label = { Text("Usual bedtime (used when there's no sleep data)") }, singleLine = true, isError = bedM == null, modifier = Modifier.fillMaxWidth())
                Text("Caffeine timing is worked out for you from your sleep (adult-average 5 hour half-life). Nothing to choose.",
                    style = NoopType.caption, color = Palette.textTertiary)
            }
        },
        confirmButton = {
            TextButton(enabled = windowOk && keyLooksOk && bedM != null, onClick = {
                if (key.isNotBlank()) NutritionStore.saveAnthropicKey(context, key)
                NutritionStore.setCoachModel(context, model)
                if (wakeM != null && sleepM != null) NutritionStore.setPaceWindow(context, wakeM, sleepM)
                if (bedM != null) NutritionStore.setUsualBedMinute(context, bedM)
                onDismiss()
            }) { Text("Save", color = Palette.accent) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = Palette.textSecondary) } },
    )
}


/**
 * Calorie target with a live protein / carbs / fat split worked out from it ([MacroSplit]). The split is
 * applied by default; untick it to keep the macro targets you set by hand. Each macro can still be
 * changed on its own afterwards by tapping its row.
 */
@Composable
private fun CalorieTargetDialog(current: Double, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var text by remember { mutableStateOf(if (current > 0) current.roundToInt().toString() else "") }
    var applySplit by remember { mutableStateOf(true) }
    val weightKg = remember {
        val p = context.getSharedPreferences(ProfileStore.PREFS, android.content.Context.MODE_PRIVATE)
        if (p.contains("weight_kg")) runCatching { ProfileStore(p).weightKg }.getOrNull() else null
    }
    val kcal = text.trim().toDoubleOrNull()
    val valid = kcal != null && kcal >= 0 && kcal <= 8000
    val split = if (valid && kcal!! > 0) com.noop.nutrition.MacroSplit.recommend(kcal, weightKg) else null
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.surfaceRaised,
        title = { Text("Calorie target", style = NoopType.headline, color = Palette.textPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Daily calories to aim for. Red when you're behind pace, amber when you go more than 10% over. Enter 0 to turn it off.",
                    style = NoopType.subhead, color = Palette.textSecondary)
                OutlinedTextField(
                    value = text, onValueChange = { s -> text = s.filter { it.isDigit() }.take(5) },
                    singleLine = true, suffix = { Text("kcal", style = NoopType.body, color = Palette.textSecondary) },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                    isError = text.isNotBlank() && !valid,
                )
                if (split != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { applySplit = !applySplit },
                    ) {
                        androidx.compose.material3.Checkbox(checked = applySplit, onCheckedChange = { applySplit = it })
                        Text("Also set protein, carbs and fat from this", style = NoopType.body, color = Palette.textPrimary)
                    }
                    Text(
                        "Protein ${split.protein} g · Carbs ${split.carbs} g · Fat ${split.fat} g",
                        style = NoopType.subhead, color = if (applySplit) Palette.textPrimary else Palette.textTertiary,
                    )
                    Text(
                        (if (weightKg != null) "Protein is 1.6 g per kg of your body weight" else "Protein is 25% of calories (add your weight in Settings to base it on that)") +
                            ", fat 30%, carbs the rest. You can still change each one afterwards by tapping it.",
                        style = NoopType.caption, color = Palette.textTertiary,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                val k = kcal ?: return@TextButton
                NutritionStore.setTarget(context, NutrientMetric.CALORIES, k)
                if (applySplit && split != null) {
                    NutritionStore.setTarget(context, NutrientMetric.PROTEIN, split.protein.toDouble())
                    NutritionStore.setTarget(context, NutrientMetric.CARBS, split.carbs.toDouble())
                    NutritionStore.setTarget(context, NutrientMetric.FAT, split.fat.toDouble())
                }
                onDismiss()
            }) { Text("Save", color = if (valid) Palette.accent else Palette.textTertiary) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = Palette.textSecondary) } },
    )
}
