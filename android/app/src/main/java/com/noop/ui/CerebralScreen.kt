@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.noop.ui

import android.app.TimePickerDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.noop.cerebral.CerebralHabit
import com.noop.cerebral.CerebralLoader
import com.noop.cerebral.CerebralScore
import com.noop.cerebral.CerebralStore
import com.noop.cerebral.CerebralSymptom
import com.noop.cerebral.HabitGroup
import com.noop.cerebral.HabitKind
import com.noop.cerebral.SymptomTrigger
import com.noop.cerebral.SymptomType
import com.noop.nutrition.NutritionStore
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Fork: the Cerebral tab. The daily routine for better blood flow to the brain, a symptom log with times,
 * the morning stand-up check, water toward the Nutrition target, and the rolling Cerebral score with what
 * moved it. Workouts, water, protein and sleep fill themselves in from where they are already recorded.
 *
 * It logs and coaches; it does not diagnose.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CerebralScreen(vm: AppViewModel, onOpenStandUp: () -> Unit = {}, onOpenCoach: (String?) -> Unit = {}) {
    val context = LocalContext.current
    val app = context.applicationContext
    val scope = rememberCoroutineScope()
    val profile = remember { ProfileStore.from(app) }
    val showDayCycleBackground = remember { NoopPrefs.showDayCycleBackground(context) }
    val skyBehindCards = remember { NoopPrefs.skyBehindCards(context) }

    val cerebralChanges by CerebralStore.changes.collectAsStateWithLifecycle()
    val nutritionChanges by NutritionStore.changes.collectAsStateWithLifecycle()
    val workouts by vm.workouts.collectAsStateWithLifecycle()
    var state by remember { mutableStateOf<CerebralLoader.State?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(cerebralChanges, nutritionChanges, workouts.size, refresh) {
        state = runCatching { CerebralLoader.load(app, vm.repo, vm.activeStrapId) }.getOrNull()
    }

    var selected by remember { mutableIntStateOf(0) } // 0 = today, 6 = six days ago
    var logging by remember { mutableStateOf<SymptomType?>(null) }
    var editing by remember { mutableStateOf<CerebralSymptom?>(null) }
    var editList by remember { mutableStateOf(false) }

    ScreenScaffold(
        title = "Cerebral",
        subtitle = "Your routine for better blood flow to the brain, your symptoms, and how the week is going.",
        topBackground = screenBackdropSlot(showDayCycleBackground, skyBehindCards),
        fullBleedBackground = screenBackdropFullBleed(showDayCycleBackground, skyBehindCards),
    ) {
        val s = state
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            ScoreCard(s)

            val view = s?.days?.getOrNull(selected)
            DayStrip(s, selected) { selected = it }

            if (selected == 0) {
                StandUpTodayCard(vm = vm, age = profile.age, onOpen = onOpenStandUp)
                WaterCard(view, onAdd = { ml -> scope.launch { NutritionStore.addWater(app, vm.repo, ml) } })
            }

            ChecklistCard(
                view = view,
                onToggle = { h, done -> view?.let { CerebralStore.setTick(app, it.day, h.id, done) } },
                onCount = { h, delta -> view?.let { CerebralStore.addCount(app, it.day, h.id, delta) } },
                onEdit = { editList = true },
            )

            SymptomsCard(
                view = view,
                isToday = selected == 0,
                onLog = { logging = it },
                onEdit = { editing = it },
                onDelete = { CerebralStore.deleteSymptom(app, it.id) },
            )

            if (view != null && view.workouts.isNotEmpty()) WorkoutsCard(view)
            if (view != null) MovedCard(view)

            NoopCard(padding = 16.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Ask the coach to log a symptom or tick a habit, or how your week is going.",
                        style = NoopType.subhead, color = Palette.textSecondary,
                    )
                    PrimaryActionButton("Ask the coach about my week", Icons.Filled.AutoAwesome) {
                        onOpenCoach("How is my Cerebral week going, and what should I focus on tomorrow?")
                    }
                }
            }
            Text(
                "This tab logs and coaches, it does not diagnose. Dizziness on standing, ringing in the ears and new " +
                    "headaches are worth showing a doctor, and these dated logs and stand-up readings help that visit.",
                style = NoopType.caption, color = Palette.textTertiary,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            Spacer(Modifier.height(8.dp))
        }
    }

    logging?.let { type ->
        val dayView = state?.days?.getOrNull(selected)
        SymptomDialog(
            initial = null,
            type = type,
            day = dayView?.day ?: CerebralStore.todayKey(),
            onDismiss = { logging = null },
            onSave = { ts, t, sev, trig, note, custom ->
                logging = null
                scope.launch {
                    val hr = CerebralLoader.heartRateAround(vm.repo, vm.activeStrapId, ts)
                    CerebralStore.addSymptom(app, CerebralStore.newSymptom(ts, t, sev, trig, note, custom, hr))
                }
            },
        )
    }
    editing?.let { sym ->
        SymptomDialog(
            initial = sym,
            type = sym.type,
            day = sym.day,
            onDismiss = { editing = null },
            onSave = { ts, t, sev, trig, note, custom ->
                editing = null
                scope.launch {
                    val hr = if (ts != sym.ts) CerebralLoader.heartRateAround(vm.repo, vm.activeStrapId, ts) else sym.hrBpm
                    CerebralStore.updateSymptom(app, sym.copy(ts = ts, type = t, severity = sev, trigger = trig,
                        note = note?.takeIf { it.isNotBlank() }, customName = custom?.takeIf { it.isNotBlank() }, hrBpm = hr))
                }
            },
        )
    }
    if (editList) EditListDialog(onDismiss = { editList = false; refresh++ })
}

// ------------------------------------------------------------------ score

@Composable
private fun ScoreCard(s: CerebralLoader.State?) {
    NoopCard(padding = 18.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Overline("Cerebral score")
            val rolling = s?.rolling
            Row(verticalAlignment = Alignment.Bottom) {
                Text(rolling?.roundToInt()?.toString() ?: "–", style = NoopType.number(44f),
                    color = rolling?.let { Palette.recoveryColor(it) } ?: Palette.textSecondary)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f).padding(bottom = 6.dp)) {
                    Text("rolling 7 days", style = NoopType.subhead, color = Palette.textSecondary)
                    s?.today?.let { t ->
                        Text("Today so far ${t.result.score.roundToInt()}", style = NoopType.caption, color = Palette.textTertiary)
                    }
                }
                val spark = s?.days?.filter { it.counts }?.reversed()?.map { it.result.score }.orEmpty()
                if (spark.size >= 2) MiniSpark(spark, Palette.accent, Modifier.width(96.dp).height(36.dp))
            }
            Text(
                "Each day mixes your routine (60%), your symptoms (25%) and band readings (15%). Recent days count more, " +
                    "so one missed day nudges the score instead of crashing it.",
                style = NoopType.caption, color = Palette.textTertiary,
            )
        }
    }
}

@Composable
private fun DayStrip(s: CerebralLoader.State?, selected: Int, onSelect: (Int) -> Unit) {
    val days = s?.days ?: return
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        days.indices.reversed().forEach { i ->
            val d = days[i]
            val date = LocalDate.parse(d.day)
            val on = i == selected
            val shape = RoundedCornerShape(12.dp)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(shape)
                    .background(if (on) Palette.accent.copy(alpha = 0.18f) else Palette.surfaceInset)
                    .border(1.dp, if (on) Palette.accent else Palette.hairline, shape)
                    .clickable { onSelect(i) }
                    .padding(vertical = 6.dp)
                    .semantics { contentDescription = "Show ${date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())}" },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(if (i == 0) "Today" else date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()),
                    style = NoopType.footnote, color = Palette.textSecondary, maxLines = 1)
                Text(if (d.counts) d.result.score.roundToInt().toString() else "–", style = NoopType.subhead,
                    color = if (d.counts) Palette.recoveryColor(d.result.score) else Palette.textTertiary)
            }
        }
    }
}

// ------------------------------------------------------------------ water

@Composable
private fun WaterCard(view: CerebralLoader.DayView?, onAdd: (Int) -> Unit) {
    NoopCard(padding = 16.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Overline("Water")
            val ml = view?.waterMl ?: 0.0
            val target = view?.waterTargetMl ?: 0.0
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.WaterDrop, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(String.format(Locale.US, "%.1f of %.1f L", ml / 1000.0, target / 1000.0), style = NoopType.headline,
                    color = Palette.textPrimary, modifier = Modifier.weight(1f))
                SmallPill("+250 ml") { onAdd(250) }
                Spacer(Modifier.width(6.dp))
                SmallPill("+500 ml") { onAdd(500) }
            }
            ProgressBar(if (target > 0) (ml / target).toFloat() else 0f)
            Text("Saved to Nutrition, which sets the target. Sip steadily through the day rather than a litre at once.",
                style = NoopType.caption, color = Palette.textTertiary)
        }
    }
}

@Composable
private fun ProgressBar(fraction: Float, color: Color = Palette.accent) {
    val f = fraction.coerceIn(0f, 1f)
    Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(Palette.surfaceInset)) {
        if (f > 0f) Box(Modifier.fillMaxWidth(f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(color))
    }
}

@Composable
private fun SmallPill(label: String, selected: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Text(
        label,
        style = NoopType.caption,
        color = if (selected) Palette.surfaceBase else Palette.textPrimary,
        modifier = Modifier
            .clip(shape)
            .background(if (selected) Palette.accent else Palette.surfaceInset)
            .border(1.dp, if (selected) Palette.accent else Palette.hairline, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .semantics { contentDescription = label },
    )
}

// ------------------------------------------------------------------ checklist

@Composable
private fun ChecklistCard(
    view: CerebralLoader.DayView?,
    onToggle: (CerebralHabit, Boolean) -> Unit,
    onCount: (CerebralHabit, Int) -> Unit,
    onEdit: () -> Unit,
) {
    NoopCard(padding = 16.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Overline("Daily checklist", modifier = Modifier.weight(1f))
                view?.let {
                    val done = it.habits.count { h -> h.done }
                    Text("$done of ${it.habits.size} done", style = NoopType.caption, color = Palette.textTertiary)
                }
                IconButton(onClick = onEdit) {
                    Icon(Icons.Filled.Edit, contentDescription = "Edit the checklist", tint = Palette.textSecondary, modifier = Modifier.size(18.dp))
                }
            }
            if (view == null) {
                Text("Loading…", style = NoopType.subhead, color = Palette.textTertiary)
                return@Column
            }
            HabitGroup.entries.forEach { g ->
                val items = view.habits.filter { it.habit.group == g }
                if (items.isEmpty()) return@forEach
                Text(g.label, style = NoopType.footnote, color = Palette.textTertiary, modifier = Modifier.padding(top = 6.dp))
                items.forEach { h -> HabitRow(h, onToggle, onCount) }
            }
            Text("Items marked auto fill themselves from Nutrition, your recorded workouts and the band. Workouts never need entering here.",
                style = NoopType.caption, color = Palette.textTertiary, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

@Composable
private fun HabitRow(
    h: CerebralScore.HabitState,
    onToggle: (CerebralHabit, Boolean) -> Unit,
    onCount: (CerebralHabit, Int) -> Unit,
) {
    val habit = h.habit
    // Protein ticks itself from logged meals; with no meals logged it can be ticked by hand.
    val tappable = habit.kind == HabitKind.MANUAL || habit.kind == HabitKind.AUTO_PROTEIN
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .let { if (tappable) it.clickable { onToggle(habit, !h.done) } else it }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (h.done) Icons.Filled.CheckCircle else Icons.Outlined.Circle,
            contentDescription = if (h.done) "Done" else "Not done",
            tint = when {
                h.done -> Palette.statusPositive
                h.credit > 0 -> Palette.statusWarning
                else -> Palette.textTertiary
            },
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(habit.label, style = NoopType.body, color = Palette.textPrimary, modifier = Modifier.weight(1f, fill = false))
                if (habit.isAuto) {
                    Spacer(Modifier.width(6.dp))
                    Text("auto", style = NoopType.footnote, color = Palette.accent)
                }
            }
            val sub = listOfNotNull(h.detail, habit.hint).joinToString(" · ")
            if (sub.isNotEmpty()) Text(sub, style = NoopType.caption, color = Palette.textTertiary)
            if (habit.kind == HabitKind.COUNTER || habit.kind == HabitKind.AUTO_WATER || habit.kind == HabitKind.AUTO_ZONE2 ||
                habit.kind == HabitKind.AUTO_SLEEP) {
                Spacer(Modifier.height(4.dp))
                ProgressBar(h.credit.toFloat(), if (h.done) Palette.statusPositive else Palette.accent)
            }
        }
        if (habit.kind == HabitKind.COUNTER) {
            IconButton(onClick = { onCount(habit, -1) }) {
                Icon(Icons.Filled.Remove, contentDescription = "One less ${habit.label}", tint = Palette.textSecondary)
            }
            IconButton(onClick = { onCount(habit, 1) }) {
                Icon(Icons.Filled.Add, contentDescription = "One more ${habit.label}", tint = Palette.accent)
            }
        }
    }
}

@Composable
private fun EditListDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current.applicationContext
    var version by remember { mutableIntStateOf(0) }
    val all = remember(version) { CerebralStore.allHabits(ctx) }
    val hidden = remember(version) { CerebralStore.hiddenIds(ctx) }
    var newName by remember { mutableStateOf("") }
    var newGroup by remember { mutableStateOf(HabitGroup.DAYTIME) }
    var newWeight by remember { mutableIntStateOf(2) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.surfaceRaised,
        title = { Text("Edit the checklist", style = NoopType.headline, color = Palette.textPrimary) },
        text = {
            androidx.compose.foundation.lazy.LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                item {
                    Text("Switch an item off to leave it out of the list and the score.", style = NoopType.caption, color = Palette.textTertiary)
                }
                item {
                    // Fork: automatic desk resets on the band.
                    val auto = remember(version) { CerebralStore.deskAutoEnabled(ctx) }
                    val buzzOn = remember(version) { CerebralStore.deskBuzzEnabled(ctx) }
                    val sitMin = remember(version) { CerebralStore.deskSitMinutes(ctx) }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 6.dp)) {
                        Overline("Desk resets on the band")
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Count my walks after sitting", style = NoopType.body, color = Palette.textPrimary, modifier = Modifier.weight(1f))
                            Switch(checked = auto, onCheckedChange = { CerebralStore.setDeskAutoEnabled(ctx, it); version++ })
                        }
                        if (auto) Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Buzz me after a long sit", style = NoopType.body, color = Palette.textPrimary, modifier = Modifier.weight(1f))
                            Switch(checked = buzzOn, onCheckedChange = { CerebralStore.setDeskBuzzEnabled(ctx, it); version++ })
                        }
                        if (auto && buzzOn) {
                            Text("Buzz after sitting for", style = NoopType.caption, color = Palette.textTertiary)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(30, 45, 60, 90).forEach { m -> SmallPill("$m min", selected = m == sitMin) { CerebralStore.setDeskSitMinutes(ctx, m); version++ } }
                            }
                            Text("One very light buzz, once per sit. None in the first hour after you wake, the hour before your usual bedtime, or when you're already up. The band shares motion every 7 to 15 minutes, so the buzz and the count can land that much late.",
                                style = NoopType.caption, color = Palette.textTertiary)
                        }
                    }
                }
                items(all.size) { i ->
                    val h = all[i]
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(h.label, style = NoopType.body, color = Palette.textPrimary)
                            Text("${h.group.label} · ${weightLabel(h.weight)}${if (h.isAuto) " · auto" else ""}",
                                style = NoopType.caption, color = Palette.textTertiary)
                        }
                        if (h.custom) {
                            IconButton(onClick = { CerebralStore.deleteCustomHabit(ctx, h.id); version++ }) {
                                Icon(Icons.Filled.Delete, contentDescription = "Delete ${h.label}", tint = Palette.textSecondary)
                            }
                        }
                        Switch(checked = h.id !in hidden, onCheckedChange = { on -> CerebralStore.setHidden(ctx, h.id, !on); version++ })
                    }
                }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 10.dp)) {
                        Overline("Add your own")
                        OutlinedTextField(value = newName, onValueChange = { newName = it.take(60) }, singleLine = true,
                            placeholder = { Text("e.g. Magnesium glycinate") }, modifier = Modifier.fillMaxWidth())
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            HabitGroup.entries.forEach { g -> SmallPill(g.label, selected = g == newGroup) { newGroup = g } }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            (1..3).forEach { w -> SmallPill(weightLabel(w), selected = w == newWeight) { newWeight = w } }
                        }
                        TextButton(enabled = newName.isNotBlank(), onClick = {
                            CerebralStore.addCustomHabit(ctx, newName, newGroup, newWeight)
                            newName = ""; version++
                        }) { Text("Add item", color = Palette.accent) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done", color = Palette.accent) } },
    )
}

private fun weightLabel(w: Int) = when (w) { 3 -> "High"; 2 -> "Medium"; else -> "Low" }

// ------------------------------------------------------------------ symptoms

private val TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

private fun timeLabel(ts: Long): String = Instant.ofEpochSecond(ts).atZone(CerebralStore.zone()).toLocalTime().format(TIME_FMT)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SymptomsCard(
    view: CerebralLoader.DayView?,
    isToday: Boolean,
    onLog: (SymptomType) -> Unit,
    onEdit: (CerebralSymptom) -> Unit,
    onDelete: (CerebralSymptom) -> Unit,
) {
    NoopCard(padding = 16.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Overline(if (isToday) "Symptoms today" else "Symptoms")
            Text("Tap to log. You can set the time, how strong it was and what set it off.", style = NoopType.caption, color = Palette.textTertiary)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SymptomType.entries.forEach { t -> SmallPill(t.label) { onLog(t) } }
            }
            val list = view?.symptoms.orEmpty()
            if (list.isEmpty()) {
                Text(if (isToday) "Nothing logged today." else "Nothing logged that day.", style = NoopType.subhead, color = Palette.textSecondary)
            } else {
                list.sortedByDescending { it.ts }.forEach { s ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onEdit(s) }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(timeLabel(s.ts), style = NoopType.subhead, color = Palette.textSecondary, modifier = Modifier.width(48.dp))
                        Column(Modifier.weight(1f)) {
                            Text(s.name, style = NoopType.body, color = Palette.textPrimary)
                            Text(
                                listOfNotNull(
                                    "severity ${s.severity}/5",
                                    s.trigger?.label?.lowercase(),
                                    s.hrBpm?.let { "HR ${it.roundToInt()} bpm" },
                                    s.note,
                                ).joinToString(" · "),
                                style = NoopType.caption, color = Palette.textTertiary,
                            )
                        }
                        SeverityDot(s.severity)
                        IconButton(onClick = { onDelete(s) }) {
                            Icon(Icons.Filled.Delete, contentDescription = "Delete ${s.name} at ${timeLabel(s.ts)}", tint = Palette.textTertiary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SeverityDot(sev: Int) {
    val c = when {
        sev >= 4 -> Palette.statusCritical
        sev == 3 -> Palette.statusWarning
        else -> Palette.statusPositive
    }
    Box(Modifier.size(10.dp).clip(CircleShape).background(c))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SymptomDialog(
    initial: CerebralSymptom?,
    type: SymptomType,
    day: String,
    onDismiss: () -> Unit,
    onSave: (Long, SymptomType, Int, SymptomTrigger?, String?, String?) -> Unit,
) {
    val context = LocalContext.current
    val zone = CerebralStore.zone()
    val dayDate = LocalDate.parse(day)
    val isToday = dayDate == LocalDate.now(zone)
    val defaultTs = initial?.ts ?: if (isToday) System.currentTimeMillis() / 1000L
        else dayDate.atTime(12, 0).atZone(zone).toEpochSecond()
    var ts by remember { mutableStateOf(defaultTs) }
    var t by remember { mutableStateOf(type) }
    var severity by remember { mutableIntStateOf(initial?.severity ?: 2) }
    var trigger by remember { mutableStateOf(initial?.trigger) }
    var note by remember { mutableStateOf(initial?.note.orEmpty()) }
    var custom by remember { mutableStateOf(initial?.customName.orEmpty()) }
    val nowSec = System.currentTimeMillis() / 1000L
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.surfaceRaised,
        title = { Text(if (initial == null) "Log ${t.label.lowercase()}" else "Edit symptom", style = NoopType.headline, color = Palette.textPrimary) },
        text = {
            androidx.compose.foundation.lazy.LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item { Column {
                    Overline("Symptom")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SymptomType.entries.forEach { st -> SmallPill(st.label, selected = st == t) { t = st } }
                    }
                    if (t == SymptomType.OTHER) {
                        OutlinedTextField(value = custom, onValueChange = { custom = it.take(60) }, singleLine = true,
                            placeholder = { Text("What was it?") }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                    }
                } }
                item { Column {
                    Overline("Time")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(timeLabel(ts), style = NoopType.headline, color = Palette.textPrimary, modifier = Modifier.weight(1f))
                        TextButton(onClick = {
                            val lt = Instant.ofEpochSecond(ts).atZone(zone).toLocalTime()
                            TimePickerDialog(context, { _, h, m ->
                                val picked = dayDate.atTime(h, m).atZone(zone).toEpochSecond()
                                ts = if (isToday) picked.coerceAtMost(nowSec) else picked
                            }, lt.hour, lt.minute, true).show()
                        }) { Text("Change", color = Palette.accent) }
                    }
                    if (isToday && initial == null) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(0 to "Now", 15 to "15 min ago", 30 to "30 min ago", 60 to "1 h ago").forEach { (m, label) ->
                                SmallPill(label, selected = abs(ts - (nowSec - m * 60)) < 60) { ts = nowSec - m * 60L }
                            }
                        }
                    }
                } }
                item { Column {
                    Overline("How strong (1 mild to 5 severe)")
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        (1..5).forEach { v -> SmallPill("$v", selected = v == severity) { severity = v } }
                    }
                } }
                item { Column {
                    Overline("What set it off (optional)")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SymptomTrigger.entries.forEach { tr -> SmallPill(tr.label, selected = tr == trigger) { trigger = if (trigger == tr) null else tr } }
                    }
                } }
                item {
                    OutlinedTextField(value = note, onValueChange = { note = it.take(300) }, placeholder = { Text("Note (optional)") },
                        modifier = Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(ts, t, severity, trigger, note.trim().ifEmpty { null }, custom.trim().ifEmpty { null }) }) {
                Text("Save", color = Palette.accent)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = Palette.textSecondary) } },
    )
}

// ------------------------------------------------------------------ workouts + breakdown

@Composable
private fun WorkoutsCard(view: CerebralLoader.DayView) {
    NoopCard(padding = 16.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Overline("Workouts")
            view.result.workoutImpacts.forEach { w ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(w.label, style = NoopType.body, color = Palette.textPrimary)
                        Text(w.reason, style = NoopType.caption, color = Palette.textTertiary)
                    }
                    PointsText(w.points * CerebralScore.EFFORT_WEIGHT)
                }
            }
            Text("From your recorded and detected workouts. Time in Zone 2–3 and strength work help; long stretches in Zone 4–5 count against the day.",
                style = NoopType.caption, color = Palette.textTertiary)
        }
    }
}

@Composable
private fun MovedCard(view: CerebralLoader.DayView) {
    NoopCard(padding = 16.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Overline("What moved the score")
            val r = view.result
            Text(
                "Day score ${r.score.roundToInt()} · routine ${r.effort.roundToInt()} · symptoms ${r.symptoms.roundToInt()}" +
                    (r.markers?.let { " · band ${it.roundToInt()}" } ?: ""),
                style = NoopType.subhead, color = Palette.textSecondary,
            )
            val ups = r.contributions.filter { it.points > 0 }.take(6)
            val downs = r.contributions.filter { it.points < 0 }.take(6)
            if (ups.isNotEmpty()) {
                Text("Helped", style = NoopType.footnote, color = Palette.textTertiary, modifier = Modifier.padding(top = 4.dp))
                ups.forEach { ContributionRow(it) }
            }
            if (downs.isNotEmpty()) {
                Text("Held it back", style = NoopType.footnote, color = Palette.textTertiary, modifier = Modifier.padding(top = 4.dp))
                downs.forEach { ContributionRow(it) }
            }
        }
    }
}

@Composable
private fun ContributionRow(c: CerebralScore.Contribution) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(c.label, style = NoopType.body, color = Palette.textPrimary)
            Text(c.detail, style = NoopType.caption, color = Palette.textTertiary)
        }
        PointsText(c.points)
    }
}

@Composable
private fun PointsText(points: Double) {
    val rounded = (points * 10).roundToInt() / 10.0
    val txt = when {
        rounded > 0 -> "+" + String.format(Locale.US, "%.1f", rounded)
        rounded < 0 -> String.format(Locale.US, "%.1f", rounded)
        else -> "0"
    }
    Text(txt, style = NoopType.headline, color = when {
        rounded > 0 -> Palette.statusPositive
        rounded < 0 -> Palette.statusCritical
        else -> Palette.textSecondary
    })
}
