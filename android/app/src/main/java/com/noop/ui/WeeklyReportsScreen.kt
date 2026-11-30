package com.noop.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.filled.Chat
import com.noop.analytics.WeeklyReport
import com.noop.analytics.WeeklyReportStore
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Fork: Weekly reports. One report per finished week (Monday to Sunday), kept on the phone, newest first,
 * plus a live "this week so far". Each shows this week against last week, what went well, and what to
 * change next week, with a button to talk it through with the coach.
 */
@Composable
fun WeeklyReportsScreen(vm: AppViewModel, onOpenCoach: () -> Unit = {}) {
    val context = LocalContext.current
    var reports by remember { mutableStateOf(WeeklyReportStore.all(context)) }
    var current by remember { mutableStateOf<WeeklyReport?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(refresh) {
        runCatching { WeeklyReportStore.generateMissing(context, vm.repo, vm.activeStrapId) }
        reports = WeeklyReportStore.all(context)
        current = runCatching {
            WeeklyReportStore.buildFor(context, vm.repo, vm.activeStrapId, WeeklyReportStore.mondayOf(LocalDate.now()))
        }.getOrNull()
        if (expanded == null) expanded = reports.firstOrNull()?.weekStart
    }

    fun discuss(r: WeeklyReport, live: Boolean) {
        CoachHandoff.pendingPrompt = "Here is my weekly report for ${rangeLabel(r)}${if (live) " (week so far)" else ""}:\n" +
            r.plainText() + "\nWhat are the most important things for me to change next week, and why?"
        onOpenCoach()
    }

    LazyScreenScaffold(
        title = "Weekly reports",
        subtitle = "Every week, how you did against the week before and what to change next. Kept on this phone.",
    ) {
        current?.let { c ->
            item {
                ReportCard(c, title = "This week so far", expandedDefault = true, live = true, onDiscuss = { discuss(c, true) })
            }
        }
        if (reports.isEmpty()) {
            item {
                NoopCard(padding = 18.dp) {
                    Text("Your first report appears after a full week (Monday to Sunday) with at least 3 days of data.",
                        style = NoopType.subhead, color = Palette.textSecondary)
                }
            }
        }
        reports.forEach { r ->
            item(key = r.weekStart) {
                val open = expanded == r.weekStart
                if (open) ReportCard(r, title = rangeLabel(r), expandedDefault = true, live = false, onDiscuss = { discuss(r, false) },
                    onCollapse = { expanded = null })
                else CollapsedReport(r) { expanded = r.weekStart }
            }
        }
    }
}

@Composable
private fun CollapsedReport(r: WeeklyReport, onOpen: () -> Unit) {
    val better = r.lines.count { it.verdict > 0 }
    val worse = r.lines.count { it.verdict < 0 }
    NoopCard(padding = 16.dp) {
        Row(Modifier.fillMaxWidth().clickable(onClick = onOpen), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(rangeLabel(r), style = NoopType.headline, color = Palette.textPrimary)
                Text(r.nextWeek.firstOrNull() ?: "", style = NoopType.caption, color = Palette.textTertiary, maxLines = 1)
            }
            Text("▲$better  ▼$worse", style = NoopType.subhead, color = Palette.textSecondary)
        }
    }
}

@Composable
private fun ReportCard(r: WeeklyReport, title: String, expandedDefault: Boolean, live: Boolean, onDiscuss: () -> Unit, onCollapse: (() -> Unit)? = null) {
    NoopCard(padding = 18.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Overline(if (live) "Live" else "Weekly report")
                    Text(title, style = NoopType.title2, color = Palette.textPrimary)
                }
                onCollapse?.let { TextButton(onClick = it) { Text("Close", color = Palette.textTertiary) } }
            }
            // Lines: value, last week, change arrow coloured by whether it's better.
            r.lines.forEach { l ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(l.label, style = NoopType.subhead, color = Palette.textSecondary, modifier = Modifier.weight(1f))
                    Text(l.value?.let { "${l.fmt(it)} ${l.unit}".trim() } ?: "—", style = NoopType.subhead, color = Palette.textPrimary)
                    val ch = l.change
                    if (ch != null) {
                        val col = when (l.verdict) { 1 -> Palette.statusPositive; -1 -> Palette.statusWarning; else -> Palette.textTertiary }
                        val arrow = if (kotlin.math.abs(ch) < 1e-9) "=" else if (ch > 0) "▲" else "▼"
                        Text("  $arrow${l.fmt(kotlin.math.abs(ch))}", style = NoopType.caption, color = col, modifier = Modifier.padding(start = 4.dp))
                    }
                }
            }
            Text("Arrows compare with the week before. Green is better, amber is worse.", style = NoopType.caption, color = Palette.textTertiary)
            if (r.wins.isNotEmpty()) {
                Overline("Went well")
                r.wins.forEach { Text("• $it", style = NoopType.subhead, color = Palette.statusPositive) }
            }
            Overline(if (live) "Focus for the rest of the week" else "For next week")
            r.nextWeek.forEachIndexed { i, s -> Text("${i + 1}. $s", style = NoopType.subhead, color = Palette.textPrimary) }
            Spacer(Modifier.padding(2.dp))
            PrimaryActionButton("Talk it through with the coach", androidx.compose.material.icons.Icons.Filled.Chat) { onDiscuss() }
            Text("General guidance, not medical advice.", style = NoopType.caption, color = Palette.textTertiary)
        }
    }
}

private val RANGE_FMT = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
private fun rangeLabel(r: WeeklyReport): String = runCatching {
    "${LocalDate.parse(r.weekStart).format(RANGE_FMT)} – ${LocalDate.parse(r.weekEnd).format(RANGE_FMT)}"
}.getOrDefault("${r.weekStart} – ${r.weekEnd}")
