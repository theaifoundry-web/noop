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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.noop.analytics.LabMarkerCategory
import com.noop.analytics.StandUpTest
import com.noop.analytics.StandUpTrend
import com.noop.data.LabMarkerRow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

/** Fork: loads the saved stand-up checks, oldest first, paired with their peak and lying rows. */
internal suspend fun loadStandUpPoints(vm: AppViewModel): List<StandUpTrend.Point> {
    suspend fun rows(key: String): List<Pair<Long, Double>> {
        val all = try { vm.repo.labMarkersByKey("my-whoop", key) } catch (e: Exception) { emptyList() }
        return all.mapNotNull { r -> r.value?.let { r.takenAt to it } }
    }
    return StandUpTrend.pair(rows("ortho_hr_rise"), rows("ortho_hr_peak_rise"), rows("ortho_hr_lying"))
}

/** The colour of a "stays up by" rise, from the same bands [StandUpTest.summary] explains. */
internal fun standUpColor(rise: Double, age: Int): Color = when (StandUpTest.hrBand(rise, age)) {
    StandUpTest.HrBand.USUAL -> Palette.statusPositive
    StandUpTest.HrBand.HIGH_NORMAL -> Palette.statusWarning
    StandUpTest.HrBand.ABOVE_THRESHOLD -> Palette.statusCritical
}

internal fun standUpBandLabel(rise: Double, age: Int): String = when (StandUpTest.hrBand(rise, age)) {
    StandUpTest.HrBand.USUAL -> "Usual range"
    StandUpTest.HrBand.HIGH_NORMAL -> "Higher side of normal"
    StandUpTest.HrBand.ABOVE_THRESHOLD -> "At or above the 30 bpm mark"
}

/**
 * Fork: morning stand-up check (orthostatic heart-rate test) on Today: the last result and its recent
 * shape, a button that runs the guided test, and a tap anywhere else that opens the full trend screen.
 */
@Composable
internal fun StandUpTodayCard(vm: AppViewModel, age: Int, onOpen: () -> Unit) {
    var points by remember { mutableStateOf<List<StandUpTrend.Point>>(emptyList()) }
    var reload by remember { mutableIntStateOf(0) }
    var running by remember { mutableStateOf(false) }
    LaunchedEffect(reload) { points = loadStandUpPoints(vm) }
    NoopCard(modifier = Modifier.clickable(onClick = onOpen), padding = 18.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Overline("Morning stand-up check", modifier = Modifier.weight(1f))
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Open stand-up trends",
                    tint = Palette.textTertiary, modifier = Modifier.size(20.dp))
            }
            val last = points.lastOrNull()
            if (last != null) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text("+${last.rise.roundToInt()} bpm", style = NoopType.number(30f), color = standUpColor(last.rise, age))
                            Spacer(Modifier.width(8.dp))
                            Text("on standing", style = NoopType.subhead, color = Palette.textSecondary,
                                modifier = Modifier.padding(bottom = 4.dp))
                        }
                        Text("${standUpBandLabel(last.rise, age)} · ${standUpDayLabel(last.takenAt)}",
                            style = NoopType.caption, color = Palette.textTertiary)
                    }
                    val recent = points.takeLast(14).map { it.rise }
                    if (recent.size >= 2) {
                        MiniSpark(recent, Palette.accent, Modifier.width(96.dp).height(36.dp))
                    }
                }
            } else {
                Text("How much your heart rate jumps when you stand up, tracked over time. Best right after waking, " +
                    "before coffee, with the band on.", style = NoopType.subhead, color = Palette.textSecondary)
            }
            PrimaryActionButton("Start the stand-up check", Icons.Filled.AccessibilityNew) { running = true }
        }
    }
    if (running) {
        StandUpTestDialog(vm, age, onClose = { running = false; reload++ })
    }
}

private enum class Phase { INTRO, LYING, STANDING, RESULT }

@Composable
internal fun StandUpTestDialog(vm: AppViewModel, age: Int, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val live by vm.live.collectAsStateWithLifecycle()
    var phase by remember { mutableStateOf(Phase.INTRO) }
    var lyingMin by remember { mutableIntStateOf(3) }
    var standMin by remember { mutableIntStateOf(3) }
    var elapsed by remember { mutableIntStateOf(0) }
    val lying = remember { mutableStateListOf<Pair<Int, Int>>() }
    val standing = remember { mutableStateListOf<Pair<Int, Int>>() }
    var result by remember { mutableStateOf<StandUpTest.Result?>(null) }
    var sysLying by remember { mutableStateOf("") }
    var diaLying by remember { mutableStateOf("") }
    var sysStand by remember { mutableStateOf("") }
    var diaStand by remember { mutableStateOf("") }
    var saved by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        vm.requestRealtimeHr()
        onDispose { vm.releaseRealtimeHr() }
    }
    // One sample a second while a phase runs.
    LaunchedEffect(phase) {
        if (phase != Phase.LYING && phase != Phase.STANDING) return@LaunchedEffect
        elapsed = 0
        val limit = if (phase == Phase.LYING) lyingMin * 60 else standMin * 60
        while (elapsed < limit) {
            delay(1000)
            elapsed++
            val hr = vm.live.value.heartRate
            if (hr != null && hr in 30..220) {
                if (phase == Phase.LYING) lying.add(elapsed to hr) else standing.add(elapsed to hr)
            }
        }
        if (phase == Phase.LYING) {
            vm.buzz(loops = 1) // tell them to stand without looking at the phone
            phase = Phase.STANDING
        } else {
            vm.buzz(loops = 1)
            result = StandUpTest.analyse(lying.toList(), standing.toList())
            phase = Phase.RESULT
        }
    }

    Dialog(onDismissRequest = { if (phase == Phase.INTRO || phase == Phase.RESULT) onClose() },
        properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Palette.surfaceBase).padding(20.dp)) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("Stand-up check", style = NoopType.title2, color = Palette.textPrimary)
                val hrNow = live.heartRate
                Text(if (hrNow != null) "Heart rate now: $hrNow bpm" else "Waiting for heart rate from the band…",
                    style = NoopType.headline, color = if (hrNow != null) Palette.textPrimary else Palette.statusWarning)
                when (phase) {
                    Phase.INTRO -> {
                        Text("1. Lie down flat and stay still for $lyingMin minutes.\n2. When the band buzzes, stand up in one go and stand still, " +
                            "arms relaxed, for $standMin minutes. Don't lean on anything.\n3. The band buzzes again when it's done.",
                            style = NoopType.subhead, color = Palette.textSecondary)
                        Text("If you feel faint, dizzy or your vision dims, sit or lie down straight away. Your safety matters more than the reading.",
                            style = NoopType.subhead, color = Palette.statusWarning)
                        Text("Lying time", style = NoopType.caption, color = Palette.textTertiary)
                        SegmentedPillControl(items = listOf(3, 5), selection = lyingMin, label = { "$it min" }, onSelect = { lyingMin = it })
                        Text("Standing time (10 minutes is the full clinic version)", style = NoopType.caption, color = Palette.textTertiary)
                        SegmentedPillControl(items = listOf(3, 5, 10), selection = standMin, label = { "$it min" }, onSelect = { standMin = it })
                        Text("Got a blood-pressure cuff? Take a reading at the end of lying and after standing; you can enter them at the end.",
                            style = NoopType.caption, color = Palette.textTertiary)
                        Row {
                            TextButton(onClick = onClose) { Text("Cancel", color = Palette.textSecondary) }
                            Spacer(Modifier.weight(1f))
                            TextButton(enabled = hrNow != null, onClick = { lying.clear(); standing.clear(); phase = Phase.LYING }) {
                                Text("I'm lying down, start", color = if (hrNow != null) Palette.accent else Palette.textTertiary)
                            }
                        }
                    }
                    Phase.LYING, Phase.STANDING -> {
                        val total = (if (phase == Phase.LYING) lyingMin else standMin) * 60
                        Text(if (phase == Phase.LYING) "Lie still…" else "Stand still…", style = NoopType.title2, color = Palette.accent)
                        Text("${(total - elapsed) / 60}:${String.format(Locale.US, "%02d", (total - elapsed) % 60)} left",
                            style = NoopType.number(40f), color = Palette.textPrimary)
                        PaceBar(progress = elapsed / total.toDouble(), paceFraction = 0.0, color = Palette.accent, showPaceTick = false)
                        val pts = (lying.map { it.second.toDouble() } + standing.map { it.second.toDouble() })
                        if (pts.size >= 2) {
                            TrendLines(series = listOf(TrendSeries("Heart rate", pts, Palette.statusWarning)),
                                xLabels = List(pts.size) { "" }, height = 120.dp)
                        }
                        TextButton(onClick = onClose) { Text("Stop", color = Palette.statusWarning) }
                    }
                    Phase.RESULT -> {
                        val r = result
                        if (r == null) {
                            Text("Not enough heart-rate readings to work this out. Keep the band snug and connected and try again.",
                                style = NoopType.subhead, color = Palette.statusWarning)
                            TextButton(onClick = onClose) { Text("Close", color = Palette.accent) }
                        } else {
                            val sysDrop = num(sysLying)?.let { a -> num(sysStand)?.let { a - it } }
                            val diaDrop = num(diaLying)?.let { a -> num(diaStand)?.let { a - it } }
                            Text("Lying ${r.lyingHr.roundToInt()} bpm · peak +${r.peakRise.roundToInt()} · stays up +${r.sustainedRise.roundToInt()}",
                                style = NoopType.headline, color = Palette.textPrimary)
                            listOfNotNull(r.hrAt1?.let { "1 min ${it.roundToInt()}" }, r.hrAt3?.let { "3 min ${it.roundToInt()}" },
                                r.hrAt5?.let { "5 min ${it.roundToInt()}" }, r.hrAt10?.let { "10 min ${it.roundToInt()}" })
                                .takeIf { it.isNotEmpty() }?.let { Text("Standing heart rate: " + it.joinToString(" · ") + " bpm", style = NoopType.subhead, color = Palette.textSecondary) }
                            Text(StandUpTest.summary(r, age, sysDrop, diaDrop), style = NoopType.subhead, color = Palette.textSecondary)
                            Text("Blood pressure (optional)", style = NoopType.caption, color = Palette.textTertiary)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                BpField("Lying sys", sysLying) { sysLying = it }; BpField("Lying dia", diaLying) { diaLying = it }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                BpField("Standing sys", sysStand) { sysStand = it }; BpField("Standing dia", diaStand) { diaStand = it }
                            }
                            Text("General guidance, not a diagnosis.", style = NoopType.caption, color = Palette.textTertiary)
                            Row {
                                TextButton(onClick = onClose) { Text("Discard", color = Palette.textSecondary) }
                                Spacer(Modifier.weight(1f))
                                TextButton(enabled = !saved, onClick = {
                                    saved = true
                                    scope.launch {
                                        vm.repo.upsertLabMarkers(rowsFor(r, sysDrop, diaDrop, num(sysStand), num(diaStand)))
                                        onClose()
                                    }
                                }) { Text("Save result", color = Palette.accent) }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(20.dp))
            }
        }
    }
}

@Composable
private fun BpField(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(value = value, onValueChange = { onChange(it.filter { c -> c.isDigit() }.take(3)) }, label = { Text(label) },
        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.width(150.dp), colors = coachFieldColors())
}

private fun num(s: String): Double? = s.trim().toDoubleOrNull()?.takeIf { it in 30.0..260.0 }

private fun rowsFor(r: StandUpTest.Result, sysDrop: Double?, diaDrop: Double?, sysStand: Double?, diaStand: Double?): List<LabMarkerRow> {
    val now = System.currentTimeMillis() / 1000L
    val day = Instant.ofEpochSecond(now).atZone(ZoneId.systemDefault()).toLocalDate().toString()
    val id = UUID.randomUUID().toString().take(8)
    fun row(key: String, v: Double, unit: String, cat: LabMarkerCategory = LabMarkerCategory.BLOOD_PRESSURE) = LabMarkerRow(
        id = "standup-$id-$key", deviceId = "my-whoop", markerKey = key, category = cat.raw, day = day, takenAt = now,
        value = v, unit = unit, source = "standup-test", note = "Stand-up check, ${r.standSeconds / 60} min standing")
    return buildList {
        add(row("ortho_hr_rise", r.sustainedRise, "bpm"))
        add(row("ortho_hr_peak_rise", r.peakRise, "bpm"))
        add(row("ortho_hr_lying", r.lyingHr, "bpm"))
        sysDrop?.let { add(row("ortho_sys_drop", it, "mmHg")) }
        diaDrop?.let { add(row("ortho_dia_drop", it, "mmHg")) }
        if (sysStand != null && diaStand != null) {
            add(row("bp_systolic", sysStand, "mmHg")); add(row("bp_diastolic", diaStand, "mmHg"))
        }
    }
}

private val DAY_FMT = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
internal fun standUpDayLabel(ts: Long): String = Instant.ofEpochSecond(ts).atZone(ZoneId.systemDefault()).toLocalDate().format(DAY_FMT)
