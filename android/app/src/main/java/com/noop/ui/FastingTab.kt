package com.noop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.noop.nutrition.FastingPlan
import com.noop.nutrition.FastingStore
import com.noop.nutrition.NutritionStore
import java.time.LocalDate
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Fasting window: how long you've gone since your last meal, today's eating plan (three meals and a
 * snack, each a window of time), and how your fasts have gone against the target you set, including
 * when you changed it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FastingTab() {
    val context = LocalContext.current
    val changes by NutritionStore.changes.collectAsStateWithLifecycle()
    val tick = rememberMinuteTick()
    val zone = NutritionStore.zone()
    val today = LocalDate.now(zone)

    var meals by remember { mutableStateOf<List<Long>>(emptyList()) }
    var todayEaten by remember { mutableStateOf<List<FastingPlan.Eaten>>(emptyList()) }
    var rangeDays by remember { mutableStateOf(14) }
    var editSlot by remember { mutableStateOf<FastingPlan.Slot?>(null) }
    var customTarget by remember { mutableStateOf(false) }
    var editFirstMeal by remember { mutableStateOf(false) }

    LaunchedEffect(changes, tick) {
        meals = runCatching { FastingStore.mealTimes(context, today.minusDays(400), today) }.getOrDefault(emptyList())
        todayEaten = runCatching { FastingStore.eatenOn(context, today) }.getOrDefault(emptyList())
    }

    val history = remember(changes) { FastingStore.history(context) }
    val target = FastingPlan.targetFor(today.toString(), history)
    val slots = remember(changes) { FastingStore.slots(context) }
    val custom = remember(changes) { FastingStore.isCustomPlan(context) }
    val eatStart = remember(changes) { FastingStore.eatStartMinute(context) }
    val now = remember(tick, changes) { System.currentTimeMillis() / 1000L }
    val lastMeal = meals.lastOrNull { it <= now }
    val status = FastingPlan.status(now, lastMeal, target, slots, today, zone)
    val dayMatch = FastingPlan.matchDay(slots, today, zone, todayEaten, now)
    val slotStatus = dayMatch.statuses

    // ---- hero
    NoopCard(padding = 20.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Overline("Fasting window · ${target} h fast")
            when (status.phase) {
                FastingPlan.Phase.NO_DATA -> {
                    Text("No meals logged yet", style = NoopType.title2, color = Palette.textPrimary)
                    Text("Log food on the Today tab or with the coach and your fasts are tracked from the times you ate.",
                        style = NoopType.subhead, color = Palette.textSecondary)
                }
                else -> {
                    val reached = status.sinceLastMealSec >= target * 3600L
                    val col = if (reached) Palette.statusPositive else Palette.accent
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(durationText(status.sinceLastMealSec), style = NoopType.number(34f, FontWeight.Bold), color = Palette.textPrimary)
                        Text("  since you last ate (${clockOf(status.lastMealAt!!)})", style = NoopType.subhead,
                            color = Palette.textSecondary, modifier = Modifier.padding(bottom = 6.dp))
                    }
                    PaceBar(progress = status.progress, paceFraction = 0.0, color = col, showPaceTick = false)
                    val line = when {
                        status.phase == FastingPlan.Phase.EATING_WINDOW -> {
                            val next = slotStatus.firstOrNull { it.state == FastingPlan.SlotState.NOW || it.state == FastingPlan.SlotState.UPCOMING }
                            "Eating window open until ${clockOf(status.windowClosesAt)}." +
                                (next?.let { " Next: ${it.slot.label} ${it.slot.startMin.toClock()}–${it.slot.endMin.toClock()}." } ?: "")
                        }
                        reached -> "Fast target reached at ${clockOf(status.targetReachedAt!!)}. Your eating window opens at ${clockOf(nextOpen(status, now))}."
                        else -> "Your ${target} h fast is done at ${clockOf(status.targetReachedAt!!)}. Eating window opens at ${clockOf(nextOpen(status, now))}."
                    }
                    Text(line, style = NoopType.subhead, color = Palette.textSecondary)
                }
            }
        }
    }
    Spacer(Modifier.height(14.dp))

    // ---- today's plan
    NoopCard(padding = 18.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Overline("Today's eating plan")
                Spacer(Modifier.weight(1f))
                if (custom) {
                    Text("Reset plan", style = NoopType.caption, color = Palette.accent,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { FastingStore.resetPlan(context) }.padding(6.dp))
                }
            }
            Text(
                "Eating window ${slots.first().startMin.toClock()}–${slots.last().endMin.toClock()}, then fast ${target} h. " +
                    "Meals count in the order you eat them, so your first meal is breakfast even when it's late. Tap a meal to change its window.",
                style = NoopType.caption, color = Palette.textTertiary,
            )
            slotStatus.forEach { st -> SlotRow(st) { editSlot = st.slot } }
            if (dayMatch.extras.isNotEmpty()) {
                Text("Also ate at ${dayMatch.extras.joinToString(", ") { clockOf(it) }}.",
                    style = NoopType.caption, color = Palette.textSecondary)
            }
            val gap = FastingPlan.longestGapMinutes(slots)
            Text("Longest gap between eating times: ${gap / 60} h ${gap % 60} min.", style = NoopType.caption, color = Palette.textTertiary)
        }
    }
    Spacer(Modifier.height(14.dp))

    // ---- target
    NoopCard(padding = 18.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Overline("Fasting target")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(12, 13, 14, 16).forEach { h ->
                    Chip("$h h", selected = h == target) { FastingStore.setTarget(context, h) }
                }
                Chip(if (target !in listOf(12, 13, 14, 16)) "$target h" else "Other", selected = target !in listOf(12, 13, 14, 16)) { customTarget = true }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("First meal from ${eatStart.toClock()}", style = NoopType.body, color = Palette.textPrimary)
                Spacer(Modifier.weight(1f))
                Text("Change", style = NoopType.caption, color = Palette.accent,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { editFirstMeal = true }.padding(6.dp))
            }
            Text("Changing either rebuilds the plan above. Changes count from today; earlier days keep the target they had.",
                style = NoopType.caption, color = Palette.textTertiary)
            if (target > FastingPlan.CAUTION_FAST_HOURS) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.Warning, null, tint = Palette.statusWarning, modifier = Modifier.size(16.dp))
                    Text(
                        "Fasts longer than ${FastingPlan.CAUTION_FAST_HOURS} hours make dehydration and dizziness more likely, especially with low blood pressure. " +
                            "Check this length with your doctor, and keep drinking water while you fast.",
                        style = NoopType.caption, color = Palette.statusWarning,
                    )
                }
            }
        }
    }
    Spacer(Modifier.height(14.dp))

    // ---- history
    val from = today.minusDays(rangeDays.toLong() - 1)
    val fasts = remember(meals, history, rangeDays) { FastingPlan.dailyFasts(meals, zone, history, from, today) }
    NoopCard(padding = 18.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Overline("Your fasts")
                Spacer(Modifier.weight(1f))
                listOf(14, 30, 90).forEach { d ->
                    Chip("${d}d", selected = rangeDays == d) { rangeDays = d }
                    Spacer(Modifier.width(6.dp))
                }
            }
            if (fasts.isEmpty()) {
                EmptyLine("Your overnight fasts appear here once you've logged meals on two days in a row.")
            } else {
                FastHistoryChart(from, today, fasts, history)
                val met = fasts.count { it.met }
                val avg = fasts.map { it.hours }.average()
                Text(
                    "On target $met of ${fasts.size} days · average ${String.format(java.util.Locale.US, "%.1f", avg)} h",
                    style = NoopType.subhead, color = Palette.textPrimary,
                )
                Text("Bars: green = target met, amber = short. Ticks: the target on that day.", style = NoopType.caption, color = Palette.textTertiary)
            }
            if (history.size > 1 || (history.size == 1 && history[0].fromDay > from.toString())) {
                Text("Target changes", style = NoopType.subhead, color = Palette.textPrimary)
                history.reversed().take(6).forEach {
                    Text("${it.hours} h from ${LocalDate.parse(it.fromDay).format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy"))}",
                        style = NoopType.caption, color = Palette.textSecondary)
                }
            }
        }
    }
    Spacer(Modifier.height(14.dp))

    // ---- steady blood flow tips (general guidance)
    NoopCard(padding = 18.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Overline("Eating for steady blood pressure")
            Text(
                "• Smaller meals, more often: big meals pull more blood to the gut, which can bring on dizziness. That's why the plan has three meals and a snack.\n" +
                    "• Keep meals lower in refined carbs (white bread, rice, sweets); they cause the biggest blood pressure dip after eating.\n" +
                    "• Drink a glass of water (about 350–500 ml) shortly before each meal.\n" +
                    "• If you feel light-headed after eating, sit or lie down for a bit; a gentle 10-minute walk after a meal can also help.\n" +
                    "• Caffeine with breakfast can help blood pressure in the morning; keep it inside your caffeine window.\n" +
                    "• Don't skip the planned meals to make a longer fast.",
                style = NoopType.caption, color = Palette.textSecondary,
            )
            Text(
                "General guidance from Cleveland Clinic and Merck Manual advice on blood pressure drops after meals, not medical advice. " +
                    "Your doctor's advice comes first.",
                style = NoopType.caption, color = Palette.textTertiary,
            )
        }
    }

    // ---- dialogs
    editSlot?.let { s -> SlotEditDialog(s, onDismiss = { editSlot = null }) { FastingStore.saveSlot(context, it); editSlot = null } }
    if (customTarget) {
        NumberEntryDialog(
            title = "Fasting target", message = "Hours without food each day, from ${FastingPlan.MIN_FAST_HOURS} to ${FastingPlan.MAX_FAST_HOURS}.",
            initial = target.toString(), unit = "h", min = FastingPlan.MIN_FAST_HOURS.toDouble(), max = FastingPlan.MAX_FAST_HOURS.toDouble(),
            onDismiss = { customTarget = false },
            onConfirm = { FastingStore.setTarget(context, it.roundToInt()); customTarget = false },
        )
    }
    if (editFirstMeal) {
        TimeEntryDialog("First meal from", "When your eating window starts each day (between 04:00 and 12:00).", eatStart,
            onDismiss = { editFirstMeal = false }) { FastingStore.setEatStartMinute(context, it); editFirstMeal = false }
    }
}

private fun nextOpen(status: FastingPlan.Status, now: Long): Long =
    if (now < status.windowOpensAt) status.windowOpensAt else status.windowOpensAt + 24 * 3600L

private fun durationText(sec: Long): String {
    val m = sec / 60
    return "${m / 60}h ${String.format(java.util.Locale.US, "%02d", m % 60)}m"
}

@Composable
private fun Chip(text: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        text, style = NoopType.subhead,
        color = if (selected) Palette.textPrimary else Palette.textSecondary,
        modifier = Modifier.clip(RoundedCornerShape(50))
            .background(if (selected) Palette.accent.copy(alpha = 0.25f) else Palette.surfaceInset)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

@Composable
private fun SlotRow(st: FastingPlan.SlotStatus, onClick: () -> Unit) {
    val (label, col) = when (st.state) {
        FastingPlan.SlotState.EATEN -> "Eaten ${clockOf(st.eatenAt!!)}" to Palette.statusPositive
        FastingPlan.SlotState.NOW -> "Now" to Palette.accent
        FastingPlan.SlotState.UPCOMING -> "Later" to Palette.textTertiary
        FastingPlan.SlotState.MISSED -> "Not logged" to Palette.statusWarning
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.surfaceInset)
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(col))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(st.slot.label, style = NoopType.body, color = Palette.textPrimary)
            Text("${st.slot.startMin.toClock()}–${st.slot.endMin.toClock()}" + (if (st.slot.snack) " · small" else "") +
                (if (st.offWindow) " · eaten outside this window" else ""),
                style = NoopType.caption, color = Palette.textSecondary)
        }
        StatusChip(label, col)
        Spacer(Modifier.width(6.dp))
        Icon(Icons.Filled.Edit, contentDescription = "Edit ${st.slot.label}", tint = Palette.textTertiary, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun FastHistoryChart(from: LocalDate, to: LocalDate, fasts: List<FastingPlan.DayFast>, history: List<FastingPlan.TargetChange>) {
    val byDay = fasts.associateBy { it.day }
    val days = generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(to) }.toList()
    val good = Palette.statusPositive
    val short = Palette.statusWarning
    val tickCol = Palette.textPrimary
    val grid = Palette.hairline
    val maxH = max(18.0, fasts.maxOfOrNull { it.hours } ?: 16.0)
    Canvas(Modifier.fillMaxWidth().height(150.dp)) {
        val n = days.size
        if (n == 0) return@Canvas
        val slot = size.width / n
        val bw = (slot * 0.62f).coerceAtLeast(2f)
        listOf(12.0, 16.0).forEach { h ->
            val y = size.height * (1 - (h / maxH)).toFloat()
            drawLine(grid, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
        }
        days.forEachIndexed { i, d ->
            val x = i * slot + (slot - bw) / 2
            byDay[d.toString()]?.let { f ->
                val h = (f.hours.coerceAtMost(maxH) / maxH * size.height).toFloat()
                drawRoundRect(if (f.met) good else short, Offset(x, size.height - h), Size(bw, h), CornerRadius(3f, 3f))
            }
            val t = FastingPlan.targetFor(d.toString(), history)
            val ty = size.height * (1 - (t / maxH)).toFloat()
            drawLine(tickCol, Offset(x - 1f, ty), Offset(x + bw + 1f, ty), strokeWidth = 2.5f)
        }
    }
    Row {
        Text(from.format(java.time.format.DateTimeFormatter.ofPattern("d MMM")), style = NoopType.caption, color = Palette.textTertiary)
        Spacer(Modifier.weight(1f))
        Text("dashed lines: 12 h and 16 h", style = NoopType.caption, color = Palette.textTertiary)
        Spacer(Modifier.weight(1f))
        Text("Today", style = NoopType.caption, color = Palette.textTertiary)
    }
}

/**
 * Fork: a time field that opens the system clock picker (24 h) when tapped. The old text field used the
 * number keyboard, which on many phones has no ':' key, so a time like 08:30 could not be typed.
 */
@Composable
private fun ClockPickerField(label: String, minute: Int, isError: Boolean, modifier: Modifier = Modifier, onPick: (Int) -> Unit) {
    val context = LocalContext.current
    Box(modifier) {
        OutlinedTextField(minute.toClock(), {}, readOnly = true, singleLine = true, isError = isError,
            label = { Text(label) }, modifier = Modifier.fillMaxWidth())
        Box(
            Modifier.matchParentSize().clip(RoundedCornerShape(4.dp)).clickable {
                android.app.TimePickerDialog(context, { _, h, m -> onPick(h * 60 + m) }, (minute / 60) % 24, minute % 60, true).show()
            },
        )
    }
}

@Composable
private fun TimeEntryDialog(title: String, message: String, initial: Int, onDismiss: () -> Unit, onConfirm: (Int) -> Unit) {
    var picked by remember { mutableStateOf(initial) }
    val m: Int? = picked
    val ok = picked in 4 * 60..12 * 60
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = Palette.surfaceRaised,
        title = { Text(title, style = NoopType.headline, color = Palette.textPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(message, style = NoopType.subhead, color = Palette.textSecondary)
                ClockPickerField("Time", picked, isError = !ok, modifier = Modifier.fillMaxWidth()) { picked = it }
                if (!ok) Text("Pick a time between 04:00 and 12:00.", style = NoopType.caption, color = Palette.statusWarning)
            }
        },
        confirmButton = { TextButton(enabled = ok, onClick = { m?.let(onConfirm) }) { Text("Save", color = if (ok) Palette.accent else Palette.textTertiary) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = Palette.textSecondary) } },
    )
}

@Composable
private fun SlotEditDialog(slot: FastingPlan.Slot, onDismiss: () -> Unit, onSave: (FastingPlan.Slot) -> Unit) {
    var label by remember { mutableStateOf(slot.label) }
    var start by remember { mutableStateOf(slot.startMin % 1440) }
    var end by remember { mutableStateOf(slot.endMin % 1440) }
    val s: Int? = start
    // An end earlier than the start means the window runs past midnight.
    val e: Int? = if (end <= start) end + 1440 else end
    val ok = s != null && e != null && e - s in 15..240 && label.isNotBlank()
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = Palette.surfaceRaised,
        title = { Text("Edit ${slot.label}", style = NoopType.headline, color = Palette.textPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(label, { label = it.take(24) }, singleLine = true, label = { Text("Name") })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ClockPickerField("From", start, isError = false, modifier = Modifier.weight(1f)) { start = it }
                    ClockPickerField("To", end, isError = !ok, modifier = Modifier.weight(1f)) { end = it }
                }
                Text("A window between 15 minutes and 4 hours. Windows that overlap are moved apart.",
                    style = NoopType.caption, color = Palette.textTertiary)
            }
        },
        confirmButton = {
            TextButton(enabled = ok, onClick = { onSave(slot.copy(label = label.trim(), startMin = s!!, endMin = e!!)) }) {
                Text("Save", color = if (ok) Palette.accent else Palette.textTertiary)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = Palette.textSecondary) } },
    )
}
