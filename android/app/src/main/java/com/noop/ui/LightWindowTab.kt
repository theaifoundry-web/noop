package com.noop.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.noop.nutrition.CaffeineWindowLoader
import com.noop.nutrition.LightStore
import com.noop.nutrition.LightWindow
import com.noop.nutrition.NutritionStore
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Fork: Light window. When to get daylight today for your body clock (morning light), a short vitamin-D
 * window, when to protect your skin, and when to dim the lights, from today's UV forecast where you are.
 */
@Composable
internal fun LightWindowTab(viewModel: AppViewModel, compact: Boolean = false) {
    // Fork: on Today (compact) only the headline card shows; today's plan and the location picker open on tap,
    // so a section under Your cards doesn't turn into three full cards and a text field.
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tick = rememberMinuteTick()
    var place by remember { mutableStateOf(LightStore.place(context)) }
    var plan by remember { mutableStateOf<LightWindow.Plan?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var planOpen by remember { mutableStateOf(!compact) }
    var locationOpen by remember { mutableStateOf(!compact) }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            val p = LightStore.lastKnown(context)
            if (p != null) { LightStore.savePlace(context, p); place = LightStore.place(context); refresh++ }
            else status = "Your phone has no recent location yet. Type your town instead."
        } else status = "No location permission. Type your town instead."
    }

    LaunchedEffect(place, refresh, tick / 30) {
        val pl = place ?: return@LaunchedEffect
        val zone = NutritionStore.zone()
        val today = LocalDate.now(zone)
        val dayStart = today.atStartOfDay(zone).toEpochSecond()
        val times = runCatching { CaffeineWindowLoader.load(context, viewModel.repo, viewModel.activeStrapId, null).plan }.getOrNull()
        val wake = times?.wakeEpochSec ?: (dayStart + NutritionStore.paceWindow(context).startMinute * 60L)
        val bed = times?.bedEpochSec ?: (dayStart + NutritionStore.usualBedMinute(context) * 60L)
        val fc = LightStore.forecast(context, pl, today, refresh = false)
        plan = if (fc != null) {
            status = if (fc.fromCache) "UV forecast from earlier today (offline)." else null
            LightWindow.plan(fc.hours, fc.sunrise, fc.sunset, wake, bed, estimated = false, cloudy = fc.cloudyMorning)
        } else {
            status = "No connection, so UV is estimated for a clear sky from the sun's position. Real UV is lower when it's cloudy."
            val (rise, set) = LightWindow.sunTimes(dayStart, pl.lat, pl.lon)
            LightWindow.plan(LightWindow.estimatedHours(dayStart, pl.lat, pl.lon), rise, set, wake, bed, estimated = true)
        }
    }

    // ---- location card (always available to change)
    if (place == null) {
        NoopCard(padding = 18.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Overline("Light window")
                Text("Where are you?", style = NoopType.title2, color = Palette.textPrimary)
                Text("The UV index depends on where you are. Your location is rounded to about 1 km and only that is sent to " +
                    "Open-Meteo, a free weather service, to get today's UV forecast.", style = NoopType.subhead, color = Palette.textSecondary)
                PrimaryActionButton("Use my location", Icons.Filled.LocationOn) {
                    if (LightStore.hasLocationPermission(context)) {
                        val p = LightStore.lastKnown(context)
                        if (p != null) { LightStore.savePlace(context, p); place = LightStore.place(context) }
                        else status = "Your phone has no recent location yet. Type your town instead."
                    } else permission.launch(android.Manifest.permission.ACCESS_COARSE_LOCATION)
                }
                TownSearch(query, { query = it }, searching) {
                    searching = true
                    scope.launch {
                        val p = LightStore.search(query)
                        searching = false
                        if (p != null) { LightStore.savePlace(context, p); place = LightStore.place(context) }
                        else status = "Couldn't find that town (or there's no connection)."
                    }
                }
                status?.let { Text(it, style = NoopType.caption, color = Palette.statusWarning) }
                Text("Until then, the simple rule: get outside within an hour of waking for 10–30 minutes, and dim the lights for the last 2–3 hours before bed.",
                    style = NoopType.caption, color = Palette.textTertiary)
            }
        }
        return
    }

    val p = plan
    if (p == null) { EmptyLine("Working out today's light window…"); return }
    val now = System.currentTimeMillis() / 1000L
    val (headline, sub, col) = lightHero(p, now)

    NoopCard(padding = 18.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.WbSunny, null, tint = col, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Overline("Light window · ${place?.label ?: ""}")
            }
            Text(headline, style = NoopType.title2, color = col)
            Text(sub, style = NoopType.subhead, color = Palette.textSecondary)
            UvTimeline(p, now)
            Row {
                Text(p.sunrise?.let { "Sunrise ${clockOf(it)}" } ?: "", style = NoopType.caption, color = Palette.textTertiary)
                Spacer(Modifier.weight(1f))
                Text("Peak UV ${String.format(Locale.US, "%.0f", p.peakUv)} (${LightWindow.category(p.peakUv)})" + (p.peakAt?.let { " at ${clockOf(it)}" } ?: ""),
                    style = NoopType.caption, color = Palette.textTertiary)
                Spacer(Modifier.weight(1f))
                Text(p.sunset?.let { "Sunset ${clockOf(it)}" } ?: "", style = NoopType.caption, color = Palette.textTertiary)
            }
            status?.let { Text(it, style = NoopType.caption, color = Palette.statusWarning) }
            if (compact) {
                Row {
                    Text(if (planOpen) "Hide today's plan" else "Show today's plan", style = NoopType.subhead, color = Palette.accent,
                        modifier = Modifier.clickable { planOpen = !planOpen })
                    Spacer(Modifier.weight(1f))
                    Text(if (locationOpen) "Done" else "Change location", style = NoopType.subhead, color = Palette.accent,
                        modifier = Modifier.clickable { locationOpen = !locationOpen })
                }
            }
        }
    }
    if (!planOpen && !locationOpen) return
    Spacer(Modifier.height(14.dp))

    if (planOpen) NoopCard(padding = 18.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Overline("Today's plan")
            PlanRow(Palette.statusPositive, "Morning light (body clock)", "${clockOf(p.morningStart)}–${clockOf(p.morningEnd)}",
                "About ${p.morningMinutes} minutes outside, no sunglasses needed for this, looking around rather than at the sun. Even through clouds it's far brighter than indoors. This sets your body clock so you feel sleepy at the right time tonight.")
            if (p.vitaminDStart != null && p.vitaminDEnd != null) {
                PlanRow(Palette.metricAmber, "Vitamin D (short)", "${clockOf(p.vitaminDStart)}–${clockOf(p.vitaminDEnd)}",
                    "UV 3 to 6. About 10–15 minutes with arms and legs uncovered is enough for lighter skin; darker skin needs longer. Then cover up or use sunscreen.")
            } else {
                PlanRow(Palette.textTertiary, "Vitamin D", "UV stays under 3 today",
                    "Too little UV for your skin to make much vitamin D today. Food or a supplement covers it; ask your doctor if you're unsure.")
            }
            if (p.protectStart != null && p.protectEnd != null) {
                PlanRow(Palette.statusWarning, "Protect your skin (UV 3+)", "${clockOf(p.protectStart)}–${clockOf(p.protectEnd)}",
                    "Shade, a hat, sunglasses and SPF 30+ for anything longer than a few minutes.")
            }
            if (p.strongStart != null && p.strongEnd != null) {
                PlanRow(Palette.statusCritical, "Very strong sun (UV 8+)", "${clockOf(p.strongStart)}–${clockOf(p.strongEnd)}",
                    "Keep unprotected time very short. With low blood pressure, heat also widens blood vessels: carry water and salt if your doctor agreed, and avoid standing still in the sun.")
            }
            PlanRow(Palette.sleepDeep, "Lights down", "from ${clockOf(p.dimFrom)}",
                "Dim, warm lights and screens on night mode for the last 2–3 hours before bed (${clockOf(p.bed)}). Bright evening light pushes your body clock later.")
        }
    }
    if (!locationOpen) return
    if (planOpen) Spacer(Modifier.height(14.dp))
    NoopCard(padding = 16.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Overline("Location")
            Text(place?.label?.ifBlank { "Saved location" } ?: "", style = NoopType.subhead, color = Palette.textPrimary)
            TownSearch(query, { query = it }, searching) {
                searching = true
                scope.launch {
                    val np = LightStore.search(query)
                    searching = false
                    if (np != null) { LightStore.savePlace(context, np); place = LightStore.place(context); refresh++ }
                    else status = "Couldn't find that town (or there's no connection)."
                }
            }
            Text("Use my current location", style = NoopType.subhead, color = Palette.accent,
                modifier = Modifier.clickable {
                    if (LightStore.hasLocationPermission(context)) {
                        LightStore.lastKnown(context)?.let { LightStore.savePlace(context, it); place = LightStore.place(context); refresh++ }
                    } else permission.launch(android.Manifest.permission.ACCESS_COARSE_LOCATION)
                })
            Text("Morning light timing follows expert advice on daytime and evening light (Brown et al., PLOS Biology 2022). UV categories and " +
                "protection from UV 3 follow the WHO UV index. General guidance, not medical advice.", style = NoopType.caption, color = Palette.textTertiary)
        }
    }
}


@Composable
private fun TownSearch(query: String, onQuery: (String) -> Unit, searching: Boolean, onSearch: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(value = query, onValueChange = onQuery, label = { Text("Town or city") }, singleLine = true,
            modifier = Modifier.weight(1f), colors = coachFieldColors())
        Spacer(Modifier.width(8.dp))
        androidx.compose.material3.TextButton(enabled = !searching && query.isNotBlank(), onClick = onSearch) {
            Icon(Icons.Filled.Search, null, tint = Palette.accent, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(if (searching) "…" else "Find", color = Palette.accent)
        }
    }
}

@Composable
private fun PlanRow(color: Color, title: String, time: String, body: String) {
    Row {
        Canvas(Modifier.size(10.dp, 40.dp)) { drawRoundRect(color, Offset(0f, 4f), Size(size.width * 0.6f, size.height - 8f), CornerRadius(4f, 4f)) }
        Spacer(Modifier.width(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row { Text(title, style = NoopType.subhead, color = Palette.textPrimary, modifier = Modifier.weight(1f)); Text(time, style = NoopType.subhead, color = color) }
            Text(body, style = NoopType.caption, color = Palette.textTertiary)
        }
    }
}

@Composable
private fun lightHero(p: LightWindow.Plan, now: Long): Triple<String, String, Color> = when {
    now < p.morningStart -> Triple("Morning light from ${clockOf(p.morningStart)}", "Go outside for about ${p.morningMinutes} minutes between ${clockOf(p.morningStart)} and ${clockOf(p.morningEnd)}.", Palette.statusPositive)
    now < p.morningEnd -> Triple("Good time for daylight now", "About ${p.morningMinutes} minutes outside before ${clockOf(p.morningEnd)} sets your body clock for tonight.", Palette.statusPositive)
    p.strongStart != null && p.strongEnd != null && now in p.strongStart until p.strongEnd -> Triple("Very strong sun until ${clockOf(p.strongEnd)}", "UV is 8 or more. Keep unprotected time short, find shade and drink water.", Palette.statusCritical)
    p.protectStart != null && p.protectEnd != null && now in p.protectStart until p.protectEnd -> Triple("Protect your skin until ${clockOf(p.protectEnd)}", "UV is 3 or more. Daylight still helps your body clock; use shade, a hat or SPF for longer spells.", Palette.statusWarning)
    // Fork: after sunset there is no daylight left to get, whatever the bed-time plan says.
    p.sunset != null && now >= p.sunset && now < p.dimFrom -> Triple("The sun has set", "Daylight is done for today. Dim the lights from ${clockOf(p.dimFrom)}, ready for bed at ${clockOf(p.bed)}.", Palette.textPrimary)
    now < p.dimFrom -> Triple("Daylight is still good", "Get outside if you can. Lights down from ${clockOf(p.dimFrom)}.", Palette.accent)
    else -> Triple("Time to dim the lights", "Warm, low light until bed at ${clockOf(p.bed)} helps you fall asleep.", Palette.sleepDeep)
}

/** Hourly UV bars coloured by WHO category, the morning window shaded, wake / now / bed marks. */
@Composable
private fun UvTimeline(p: LightWindow.Plan, now: Long) {
    if (p.hours.isEmpty()) return
    val from = p.hours.first().epochSec
    val to = p.hours.last().epochSec + 3600
    val low = Palette.statusPositive; val mod = Palette.metricAmber; val high = Palette.statusWarning; val vhigh = Palette.statusCritical
    val win = Palette.statusPositive.copy(alpha = 0.18f)
    val mark = Palette.textPrimary; val grid = Palette.hairline
    val maxUv = maxOf(6.0, p.peakUv)
    Canvas(Modifier.fillMaxWidth().height(110.dp)) {
        fun x(t: Long) = ((t - from).toFloat() / (to - from)).coerceIn(0f, 1f) * size.width
        drawRect(win, Offset(x(p.morningStart), 0f), Size(x(p.morningEnd) - x(p.morningStart), size.height))
        for (lvl in listOf(3.0, 6.0, 8.0)) {
            if (lvl > maxUv) continue
            val y = size.height * (1f - (lvl / maxUv).toFloat())
            drawLine(grid, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
        }
        val slot = size.width / p.hours.size
        p.hours.forEach { h ->
            if (h.uv <= 0.05) return@forEach
            val c = when { h.uv < 3 -> low; h.uv < 6 -> mod; h.uv < 8 -> high; else -> vhigh }
            val bh = (h.uv / maxUv).toFloat().coerceIn(0f, 1f) * size.height
            drawRoundRect(c, Offset(x(h.epochSec) + slot * 0.15f, size.height - bh), Size(slot * 0.7f, bh), CornerRadius(4f, 4f))
        }
        fun vline(t: Long, alpha: Float) { if (t in from..to) drawLine(mark.copy(alpha = alpha), Offset(x(t), 0f), Offset(x(t), size.height), strokeWidth = 2f) }
        vline(p.wake, 0.5f); vline(p.bed, 0.5f); vline(now, 1f)
    }
    Row {
        Text("Bars: UV each hour · shaded: morning light · lines: wake, now, bed", style = NoopType.caption, color = Palette.textTertiary)
    }
}

@Suppress("unused")
private fun r1(v: Double) = (v * 10).roundToInt() / 10.0
