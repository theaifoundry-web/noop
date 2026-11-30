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
            CaffeineWindowChart(plan, now, l.intakes.map { CaffeineWindow.Intake(it.atEpochSec, it.mg) })
            // Fork: the numbers that used to sit in a second "Caffeine in your body" card, folded in here so the
            // same bedtime limit and curve aren't explained twice on one screen.
            val overAtBed = plan.mgAtBedtime > plan.sleepSafeMg
            Row {
                TimeLabel("In you now", "${plan.mgNow.roundToInt()} mg", null)
                Spacer(Modifier.weight(1f))
                TimeLabel("At bedtime", "${plan.mgAtBedtime.roundToInt()} mg", "limit ${plan.sleepSafeMg.roundToInt()} mg",
                    valueColor = if (overAtBed) Palette.statusCritical else Palette.statusPositive)
                Spacer(Modifier.weight(1f))
                TimeLabel("Window", "${clockOf(plan.windowStartEpochSec)}–${plan.cutoffEpochSec?.let { clockOf(it) } ?: "closed"}", null)
            }
            Text(
                "Woke ${clockOf(plan.wakeEpochSec)} (${if (l.wakeFromSleepData) "from your sleep" else "your usual time"}) · " +
                    "bed ~${clockOf(plan.bedEpochSec)} (${if (l.bedFromSleepData) "your typical" else "your usual time"}).",
                style = NoopType.caption, color = Palette.textTertiary,
            )
            if (overAtBed) {
                Text(
                    "About ${plan.mgAtBedtime.roundToInt()} mg will still be in you at bedtime. In studies that much costs sleep even " +
                        "when you fall asleep fine: less deep sleep and more waking in the night.",
                    style = NoopType.caption, color = Palette.statusCritical,
                )
            }
            plan.safeAgainEpochSec?.let {
                Text("Back under the bedtime limit around ${clockOf(it)}.", style = NoopType.caption, color = Palette.textSecondary)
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
        CaffeineWindow.Phase.BEFORE_WAKE -> Triple("Not up yet", "Your window opens about 90 minutes after you wake.", Palette.textSecondary)
        CaffeineWindow.Phase.BUFFER -> Triple(
            "Hold off until ${clockOf(plan.windowStartEpochSec)}",
            if (plan.windowEmpty) "There's no room for caffeine today without affecting tonight's sleep." else
                "You're in the wake-up buffer. Your window then runs until ${cut?.let { clockOf(it) }}.",
            CAFFEINE_BUFFER,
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
private fun TimeLabel(title: String, value: String, note: String?, valueColor: Color = Palette.textPrimary) {
    Column {
        Text(title, style = NoopType.caption, color = Palette.textTertiary)
        Text(value, style = NoopType.bodyNumber, color = valueColor)
        if (note != null) Text(note, style = NoopType.footnote, color = Palette.textTertiary)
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
