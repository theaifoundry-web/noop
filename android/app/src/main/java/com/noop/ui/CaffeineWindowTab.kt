package com.noop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Coffee
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.noop.nutrition.CaffeineLogBridge
import com.noop.nutrition.CaffeineWindow
import com.noop.nutrition.CaffeineWindowLoader
import com.noop.nutrition.NutritionStore
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Caffeine Window: when caffeine helps (after the wake-up buffer) and when it starts costing tonight's
 * sleep (the cut-off), built from your own wake time, typical bedtime and last night's sleep, and updated
 * live as you log drinks. Shares one caffeine log with Insights and the food coach.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CaffeineWindowTab(viewModel: AppViewModel, onOpenSettings: () -> Unit) {
    val context = LocalContext.current
    val changes by NutritionStore.changes.collectAsStateWithLifecycle()
    val today by viewModel.today.collectAsStateWithLifecycle()
    val tick = rememberMinuteTick()
    var loaded by remember { mutableStateOf<CaffeineWindowLoader.Loaded?>(null) }
    var customOpen by remember { mutableStateOf(false) }
    var pickedPreset by remember { mutableStateOf<Pair<String, Int>?>(null) }

    LaunchedEffect(changes, tick, today?.recovery) {
        loaded = runCatching {
            CaffeineWindowLoader.load(context, viewModel.repo, viewModel.activeStrapId, today?.recovery)
        }.getOrNull()
    }
    val l = loaded
    if (l == null) {
        EmptyLine("Working out your caffeine window…")
        return
    }
    val plan = l.plan
    val now = System.currentTimeMillis() / 1000L

    // ---- hero
    val (headline, sub, color) = heroText(plan, now)
    NoopCard(padding = 18.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Coffee, contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Overline("Caffeine window")
            }
            Text(headline, style = NoopType.title2, color = color)
            Text(sub, style = NoopType.subhead, color = Palette.textSecondary)
            WindowTimeline(plan, now, l.intakes.map { it.atEpochSec })
            Row {
                TimeLabel("Woke", clockOf(plan.wakeEpochSec), if (l.wakeFromSleepData) "from your sleep" else "usual time")
                Spacer(Modifier.weight(1f))
                TimeLabel("Window", "${clockOf(plan.windowStartEpochSec)}–${plan.cutoffEpochSec?.let { clockOf(it) } ?: "closed"}", null)
                Spacer(Modifier.weight(1f))
                TimeLabel("Bed", "~${clockOf(plan.bedEpochSec)}", if (l.bedFromSleepData) "your typical" else "usual time")
            }
        }
    }
    Spacer(Modifier.height(14.dp))

    // ---- level chart
    NoopCard(padding = 18.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Overline("Caffeine in your body (estimate)")
            Row(verticalAlignment = Alignment.Bottom) {
                Text("${plan.mgNow.roundToInt()}", style = NoopType.number(30f, FontWeight.Bold), color = Palette.textPrimary)
                Text(" mg now", style = NoopType.subhead, color = Palette.textSecondary)
                Spacer(Modifier.weight(1f))
                val bedCol = if (plan.mgAtBedtime > plan.sleepSafeMg) Palette.statusCritical else Palette.statusPositive
                Text("${plan.mgAtBedtime.roundToInt()} mg at bedtime", style = NoopType.subhead, color = bedCol)
            }
            val from = plan.wakeEpochSec - 2 * 3600L
            val to = plan.bedEpochSec + 2 * 3600L
            val intakes = l.intakes.map { CaffeineWindow.Intake(it.atEpochSec, it.mg) }
            val curve = remember(plan, l.intakes) { CaffeineWindow.curve(intakes, from, to, plan.halfLifeHours, CaffeineWindow.STANDARD_CUP_MG) }
            CaffeineCurve(curve, from, to, plan.sleepSafeMg, now, plan.bedEpochSec)
            Row {
                Text(clockOf(from), style = NoopType.caption, color = Palette.textTertiary)
                Spacer(Modifier.weight(1f))
                Text("Dashed: sleep-safe level (${plan.sleepSafeMg.roundToInt()} mg)", style = NoopType.caption, color = Palette.textTertiary)
                Spacer(Modifier.weight(1f))
                Text(clockOf(to), style = NoopType.caption, color = Palette.textTertiary)
            }
            if (plan.mgAtBedtime > plan.sleepSafeMg) {
                Text(
                    "At your bedtime there will still be about ${plan.mgAtBedtime.roundToInt()} mg in your body. In studies, that much " +
                        "costs sleep even when you fall asleep fine: less deep sleep and more waking in the night.",
                    style = NoopType.caption, color = Palette.statusCritical,
                )
            }
            plan.safeAgainEpochSec?.let {
                Text("Back under the sleep-safe level around ${clockOf(it)}.", style = NoopType.caption, color = Palette.textSecondary)
            }
            if (plan.assumedDoseCount > 0) {
                Text("${plan.assumedDoseCount} drink(s) had no amount, so they're counted as a 107 mg coffee.", style = NoopType.caption, color = Palette.textTertiary)
            }
        }
    }
    Spacer(Modifier.height(14.dp))

    // ---- log a drink
    NoopCard(padding = 18.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Overline("Log a drink")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CaffeineWindow.presets.forEach { (name, mg) ->
                    DrinkChip("$name · $mg mg") { pickedPreset = name to mg }
                }
                DrinkChip("Custom…", icon = true) { customOpen = true }
            }
            val todays = l.intakes.filter { it.atEpochSec >= plan.wakeEpochSec - 6 * 3600L }.sortedByDescending { it.atEpochSec }
            if (todays.isEmpty()) {
                EmptyLine("No caffeine logged today.")
            } else {
                todays.forEach { i ->
                    val late = plan.baseCutoffEpochSec?.let { i.atEpochSec > it } ?: true
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(clockOf(i.atEpochSec), style = NoopType.captionNumber, color = Palette.textTertiary, modifier = Modifier.width(52.dp))
                        Column(Modifier.weight(1f)) {
                            Text(CaffeineLogBridge.label(context, i), style = NoopType.body, color = Palette.textPrimary)
                            Text(
                                (i.mg?.let { "${it.roundToInt()} mg" } ?: "amount not given") + if (late) " · after cut-off" else "",
                                style = NoopType.caption, color = if (late) Palette.statusCritical else Palette.textTertiary,
                            )
                        }
                        IconButton(onClick = { CaffeineLogBridge.remove(context, i.id) }) {
                            Icon(Icons.Filled.Delete, contentDescription = "Delete drink", tint = Palette.textTertiary, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
    Spacer(Modifier.height(14.dp))

    // ---- sleep adjustment
    NoopCard(padding = 18.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Bedtime, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Overline("Tuned to last night", modifier = Modifier.weight(1f))
                val adjCol = when (plan.adjustment) {
                    CaffeineWindow.SleepAdjustment.BONUS -> Palette.statusPositive
                    CaffeineWindow.SleepAdjustment.EARLY, CaffeineWindow.SleepAdjustment.GO_EASY -> Palette.statusWarning
                    else -> Palette.textTertiary
                }
                StatusChip(plan.adjustment.label, adjCol)
            }
            Text(plan.adjustment.explain, style = NoopType.subhead, color = Palette.textSecondary)
            l.lastSleepHours?.let {
                Text(String.format(java.util.Locale.US, "Last sleep: %.1f h", it), style = NoopType.caption, color = Palette.textTertiary)
            }
        }
    }
    Spacer(Modifier.height(14.dp))

    // ---- how it works
    NoopCard(padding = 18.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Overline("How it works")
            Text(
                "• Starts from when you woke up: the first 90 minutes are a buffer while your body wakes itself up.\n" +
                    "• Ends at the earliest of three limits: 8 hours after you woke; 8.8 hours before your usual bedtime " +
                    "(a 2023 review of 24 studies found a cup of coffee needs that long to stop cutting sleep short); and the point " +
                    "where today's caffeine would still leave more than ${plan.sleepSafeMg.roundToInt()} mg in you at bedtime.\n" +
                    "• Caffeine halves about every ${plan.halfLifeHours.roundToInt()} hours, so a 3 pm coffee is still about half there at 8 pm. " +
                    "Falling asleep fine doesn't mean it isn't affecting your deep sleep.\n" +
                    "• A short or restless night pulls the cut-off earlier. A good night can't push it past the bedtime limit.\n" +
                    "• It's an estimate from what you log, not a measurement.",
                style = NoopType.caption, color = Palette.textSecondary,
            )
            Text("Open settings", style = NoopType.caption, color = Palette.accent, modifier = Modifier.clickable(onClick = onOpenSettings))
        }
    }

    // ---- dialogs
    pickedPreset?.let { (name, mg) ->
        DrinkTimeDialog(
            title = "$name · $mg mg", allowMg = false,
            onDismiss = { pickedPreset = null },
            onConfirm = { at, _, _ -> CaffeineLogBridge.add(context, at, mg.toDouble(), name); pickedPreset = null },
        )
    }
    if (customOpen) {
        DrinkTimeDialog(
            title = "Custom drink", allowMg = true,
            onDismiss = { customOpen = false },
            onConfirm = { at, mg, name -> CaffeineLogBridge.add(context, at, mg, name.ifBlank { "Caffeine" }); customOpen = false },
        )
    }
}

private fun heroText(plan: CaffeineWindow.Plan, now: Long): Triple<String, String, Color> {
    val cut = plan.cutoffEpochSec
    return when (plan.phase) {
        CaffeineWindow.Phase.BEFORE_WAKE -> Triple("Rest first", "Your window opens about 90 minutes after you wake.", Palette.textSecondary)
        CaffeineWindow.Phase.BUFFER -> Triple(
            "Hold off until ${clockOf(plan.windowStartEpochSec)}",
            if (plan.windowEmpty) "There's no room for caffeine today without affecting tonight's sleep." else
                "You're in the wake-up buffer. Your window then runs until ${cut?.let { clockOf(it) }}.",
            Palette.statusWarning,
        )
        CaffeineWindow.Phase.OPEN -> {
            val minsLeft = ((cut ?: now) - now) / 60
            Triple(
                "Window open until ${clockOf(cut ?: now)}",
                if (minsLeft < 60) "Less than an hour left. After that, caffeine will still be in you at bedtime."
                else "A coffee now will have worn off enough by bedtime (~${clockOf(plan.bedEpochSec)}).",
                Palette.statusPositive,
            )
        }
        CaffeineWindow.Phase.CLOSED -> Triple(
            if (cut == null) "No more caffeine today" else "Past your cut-off (${clockOf(cut)})",
            if (cut == null) "What you've already had will still be above the sleep-safe level at bedtime."
            else "Caffeine now would still be in your system at bedtime (~${clockOf(plan.bedEpochSec)}). Try water or decaf.",
            Palette.statusCritical,
        )
        CaffeineWindow.Phase.AFTER_BEDTIME -> Triple("Time to wind down", "Your new window starts after you wake up.", Palette.textSecondary)
    }
}

@Composable
private fun TimeLabel(title: String, value: String, note: String?) {
    Column {
        Text(title, style = NoopType.caption, color = Palette.textTertiary)
        Text(value, style = NoopType.bodyNumber, color = Palette.textPrimary)
        if (note != null) Text(note, style = NoopType.footnote, color = Palette.textTertiary)
    }
}

/** Wake → bed bar: yellow buffer, green window, red after cut-off; a now marker and dots for drinks. */
@Composable
private fun WindowTimeline(plan: CaffeineWindow.Plan, now: Long, drinks: List<Long>) {
    val yellow = Palette.statusWarning
    val green = Palette.statusPositive
    val red = Palette.statusCritical
    val nowCol = Palette.textPrimary
    val dot = Palette.metricAmber
    Canvas(Modifier.fillMaxWidth().height(30.dp)) {
        val start = plan.wakeEpochSec
        val end = plan.bedEpochSec
        if (end <= start) return@Canvas
        fun x(t: Long): Float = ((t - start).toFloat() / (end - start)).coerceIn(0f, 1f) * size.width
        val h = 12.dp.toPx()
        val top = (size.height - h) / 2f
        val r = CornerRadius(h / 2f, h / 2f)
        val ws = x(plan.windowStartEpochSec)
        val cut = plan.cutoffEpochSec?.let { x(max(it, plan.windowStartEpochSec)) } ?: ws
        drawRoundRect(red.copy(alpha = 0.75f), Offset(0f, top), Size(size.width, h), r)
        if (cut > 0f) drawRoundRect(green.copy(alpha = 0.85f), Offset(0f, top), Size(cut, h), r)
        if (ws > 0f) drawRoundRect(yellow.copy(alpha = 0.9f), Offset(0f, top), Size(ws, h), r)
        drinks.filter { it in start..end }.forEach { t ->
            drawCircle(dot, radius = 4.dp.toPx(), center = Offset(x(t), size.height / 2f))
            drawCircle(Color.White, radius = 4.dp.toPx(), center = Offset(x(t), size.height / 2f), style = Stroke(1.5.dp.toPx()))
        }
        if (now in start..end) {
            val nx = x(now)
            drawLine(nowCol, Offset(nx, 0f), Offset(nx, size.height), strokeWidth = 2.5.dp.toPx(), cap = StrokeCap.Round)
        }
    }
}

@Composable
private fun CaffeineCurve(points: List<Pair<Long, Double>>, from: Long, to: Long, safeMg: Double, now: Long, bed: Long) {
    val line = Palette.metricAmber
    val safe = Palette.statusPositive
    val grid = Palette.hairline
    val nowCol = Palette.textSecondary
    val bedCol = Palette.accent
    Canvas(Modifier.fillMaxWidth().height(130.dp)) {
        if (to <= from) return@Canvas
        val maxY = max(safeMg * 2.5, points.maxOfOrNull { it.second } ?: 0.0) * 1.1
        fun x(t: Long): Float = ((t - from).toFloat() / (to - from)).coerceIn(0f, 1f) * size.width
        fun y(v: Double): Float = size.height - (v / maxY).toFloat().coerceIn(0f, 1f) * size.height
        for (i in 1..3) drawLine(grid, Offset(0f, size.height * i / 4f), Offset(size.width, size.height * i / 4f), strokeWidth = 1f)
        drawLine(safe, Offset(0f, y(safeMg)), Offset(size.width, y(safeMg)), strokeWidth = 1.5.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
        val bx = x(bed)
        drawLine(bedCol.copy(alpha = 0.6f), Offset(bx, 0f), Offset(bx, size.height), strokeWidth = 1.dp.toPx())
        if (points.isNotEmpty()) {
            val path = Path()
            points.forEachIndexed { i, (t, v) -> if (i == 0) path.moveTo(x(t), y(v)) else path.lineTo(x(t), y(v)) }
            val fill = Path().apply { addPath(path); lineTo(x(points.last().first), size.height); lineTo(x(points.first().first), size.height); close() }
            drawPath(fill, line.copy(alpha = 0.15f))
            drawPath(path, line, style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round))
        }
        if (now in from..to) {
            drawLine(nowCol, Offset(x(now), 0f), Offset(x(now), size.height), strokeWidth = 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 6f)))
        }
    }
}

@Composable
private fun DrinkChip(text: String, icon: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(Palette.metricAmber.copy(alpha = 0.14f))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon) { Icon(Icons.Filled.Add, contentDescription = null, tint = Palette.metricAmber, modifier = Modifier.size(14.dp)); Spacer(Modifier.width(4.dp)) }
        Text(text, style = NoopType.caption, color = Palette.textPrimary)
    }
}

/** Pick when the drink was had (now or an earlier time today), and for custom drinks the name + mg. */
@Composable
private fun DrinkTimeDialog(title: String, allowMg: Boolean, onDismiss: () -> Unit, onConfirm: (Long, Double?, String) -> Unit) {
    var time by remember { mutableStateOf(clockOf(System.currentTimeMillis() / 1000L)) }
    var mg by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    val parsed = runCatching { LocalTime.parse(time.trim().padStart(5, '0')) }.getOrNull()
    val mgVal = mg.trim().toDoubleOrNull()
    val mgOk = !allowMg || (mgVal != null && mgVal in 1.0..1000.0)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.surfaceRaised,
        title = { Text(title, style = NoopType.headline, color = Palette.textPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (allowMg) {
                    OutlinedTextField(name, { name = it.take(40) }, label = { Text("Drink (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(mg, { s -> mg = s.filter { it.isDigit() }.take(4) }, label = { Text("Caffeine (mg)") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), isError = mg.isNotBlank() && !mgOk, modifier = Modifier.fillMaxWidth())
                }
                OutlinedTextField(time, { s -> time = s.filter { it.isDigit() || it == ':' }.take(5) }, label = { Text("Time (HH:mm)") }, singleLine = true,
                    isError = parsed == null, modifier = Modifier.fillMaxWidth())
                Text("Defaults to now. A time later than now counts as yesterday.", style = NoopType.caption, color = Palette.textTertiary)
            }
        },
        confirmButton = {
            TextButton(enabled = parsed != null && mgOk, onClick = {
                val zone = NutritionStore.zone()
                val nowSec = System.currentTimeMillis() / 1000L
                var at = parsed!!.atDate(LocalDate.now(zone)).atZone(zone).toEpochSecond()
                if (at > nowSec + 120) at -= 86_400L
                onConfirm(at.coerceAtMost(nowSec), if (allowMg) mgVal else null, name)
            }) { Text("Log", color = Palette.accent) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = Palette.textSecondary) } },
    )
}
