package com.noop.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MonitorWeight
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.noop.ai.ReportExtractor
import com.noop.ai.ReportFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalTime
import java.util.Locale

/**
 * Fork: "Upload a report" card for the Lab Book. Pick a photo or PDF of a blood test or a smart-scale
 * report, the AI coach reads it, you check the values, and they're saved into the Lab Book (which feeds
 * the charts, Body Age and the coach).
 */
@Composable
internal fun ReportUploadCard(vm: AppViewModel, onSaved: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busyKind by remember { mutableStateOf<ReportExtractor.Kind?>(null) }
    var pendingKind by remember { mutableStateOf(ReportExtractor.Kind.BLOOD) }
    var error by remember { mutableStateOf<String?>(null) }
    var review by remember { mutableStateOf<ReportExtractor.Result?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val kind = pendingKind
        busyKind = kind
        error = null
        scope.launch {
            try {
                review = ReportExtractor.extract(context, uri, kind)
            } catch (e: Exception) {
                error = e.message ?: "Couldn't read that report."
            } finally {
                busyKind = null
            }
        }
    }

    NoopCard(padding = 18.dp, tint = Palette.metricCyan) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Upload a report", style = NoopType.headline, color = Palette.textPrimary)
            Text("A photo or PDF of a blood test or your smart-scale report. The AI coach reads every value, you check them, " +
                "then they're saved here with charts over time. They also feed your Fitness Age and the coach.",
                style = NoopType.subhead, color = Palette.textSecondary)
            PrimaryActionButton(
                if (busyKind == ReportExtractor.Kind.BLOOD) "Reading blood test…" else "Blood test (photo or PDF)",
                Icons.Filled.Science, enabled = busyKind == null,
            ) { pendingKind = ReportExtractor.Kind.BLOOD; picker.launch(arrayOf("image/*", "application/pdf")) }
            PrimaryActionButton(
                if (busyKind == ReportExtractor.Kind.SCALE) "Reading scale report…" else "Smart-scale report (photo or PDF)",
                Icons.Filled.MonitorWeight, enabled = busyKind == null,
            ) { pendingKind = ReportExtractor.Kind.SCALE; picker.launch(arrayOf("image/*", "application/pdf")) }
            error?.let { Text(it, style = NoopType.subhead, color = Palette.statusWarning) }
        }
    }

    review?.let { r ->
        LabReportReviewDialog(
            result = r,
            onDismiss = { ReportFiles.discard(context, r.reportId); review = null },
            onSave = { drafts, day, time ->
                scope.launch {
                    val saved = saveReport(context, vm, r, drafts, day, time)
                    Toast.makeText(context, "Saved ${saved.rows.size} values from your ${r.kind.label.lowercase(Locale.getDefault())} report." +
                        (if (saved.skipped > 0) " ${saved.skipped} were already saved." else ""), Toast.LENGTH_SHORT).show()
                    review = null
                    onSaved()
                }
            },
        )
    }
}

/** Fork: what [saveReport] wrote, and how many values were already saved from an earlier upload. */
internal class SavedReport(val rows: List<com.noop.data.LabMarkerRow>, val skipped: Int)

/**
 * Fork: save the values the user kept from a reviewed report into the Lab Book. One path for the Lab Book
 * upload card and the Coach's paperclip, so a report lands in the same records, charts, Blood age and
 * Fitness Age whichever way it came in.
 */
internal suspend fun saveReport(
    context: android.content.Context,
    vm: AppViewModel,
    r: ReportExtractor.Result,
    drafts: List<ReportExtractor.Draft>,
    day: LocalDate,
    time: LocalTime,
): SavedReport = withContext(Dispatchers.IO) {
    val all = ReportExtractor.rows(r, drafts, day, time)
    // Same report uploaded twice: skip values already saved for that marker on that day.
    val fresh = all.filter { row ->
        val existing = runCatching { vm.repo.labMarkersByKey("my-whoop", row.markerKey) }.getOrDefault(emptyList())
        existing.none { it.day == row.day && it.value == row.value && it.valueText == row.valueText }
    }
    vm.repo.upsertLabMarkers(fresh)
    ReportFiles.add(context, ReportFiles.Entry(r.reportId, r.kind.name, day.toString(), System.currentTimeMillis() / 1000L, fresh.size))
    if (r.kind == ReportExtractor.Kind.SCALE) updateProfileWeight(context, vm, fresh)
    SavedReport(fresh, all.size - fresh.size)
}

/** A newer scale weight becomes the profile weight (BMI, calorie targets, fitness maths use it). */
private suspend fun updateProfileWeight(context: android.content.Context, vm: AppViewModel, rows: List<com.noop.data.LabMarkerRow>) {
    val w = rows.firstOrNull { it.markerKey == "weight" && it.value != null } ?: return
    val newest = runCatching { vm.repo.labMarkersByKey("my-whoop", "weight").maxOfOrNull { it.takenAt } }.getOrNull()
    if (newest != null && newest > w.takenAt) return
    val kg = w.value ?: return
    if (kg !in 25.0..300.0) return
    runCatching { ProfileStore.from(context).weightKg = kg }
}

@Composable
internal fun LabReportReviewDialog(
    result: ReportExtractor.Result,
    onDismiss: () -> Unit,
    onSave: (List<ReportExtractor.Draft>, LocalDate, LocalTime) -> Unit,
) {
    val drafts = remember(result) { mutableStateListOf(*result.drafts.toTypedArray()) }
    var dayText by remember(result) { mutableStateOf((result.day ?: LocalDate.now()).toString()) }
    val day = runCatching { LocalDate.parse(dayText.trim()) }.getOrNull()?.takeIf { !it.isAfter(LocalDate.now()) }
    val time = result.time ?: LocalTime.of(9, 0)

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Palette.surfaceBase).padding(16.dp)) {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Check the values", style = NoopType.title2, color = Palette.textPrimary)
                Text("${result.kind.label} report. Untick anything that's wrong, or fix the number. Values are shown in the unit NOOP uses.",
                    style = NoopType.subhead, color = Palette.textSecondary)
                result.note?.let { Text(it, style = NoopType.caption, color = Palette.statusWarning) }
                OutlinedTextField(
                    value = dayText, onValueChange = { dayText = it },
                    label = { Text("Report date (YYYY-MM-DD)") }, singleLine = true,
                    isError = day == null, modifier = Modifier.fillMaxWidth(), colors = coachFieldColors(),
                )
                if (result.day == null) Text("No date found on the report, so it's set to today. Change it if needed.",
                    style = NoopType.caption, color = Palette.textTertiary)
                if (drafts.isEmpty()) {
                    Text("No values were found. Try a sharper photo, or a PDF.", style = NoopType.subhead, color = Palette.statusWarning)
                }
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(drafts, key = { _, d -> d.key }) { i, d ->
                        DraftRow(d) { drafts[i] = it }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onDismiss) { Text("Cancel", color = Palette.textSecondary) }
                    Spacer(Modifier.weight(1f))
                    val count = drafts.count { it.include && (it.value != null || it.valueText != null) }
                    TextButton(enabled = day != null && count > 0, onClick = { day?.let { onSave(drafts.toList(), it, time) } }) {
                        Text("Save $count values", color = if (day != null && count > 0) Palette.accent else Palette.textTertiary)
                    }
                }
            }
        }
    }
}

@Composable
private fun DraftRow(d: ReportExtractor.Draft, onChange: (ReportExtractor.Draft) -> Unit) {
    var text by remember(d.key) { mutableStateOf(d.value?.let { trimNum(it) } ?: (d.valueText ?: "")) }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.surfaceRaised).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = d.include, onCheckedChange = { onChange(d.copy(include = it)) })
        Column(Modifier.weight(1f)) {
            Text(d.name, style = NoopType.subhead, color = Palette.textPrimary)
            Text("On report: ${d.reportValue}" + (d.referenceText?.let { " · range $it" } ?: ""), style = NoopType.caption, color = Palette.textTertiary)
            if (d.unitProblem) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Warning, null, tint = Palette.statusWarning, modifier = Modifier.size(12.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Unit not recognised, saved as printed", style = NoopType.caption, color = Palette.statusWarning)
                }
            }
            if (!d.known) Text("New marker, kept under its own name", style = NoopType.caption, color = Palette.textTertiary)
        }
        OutlinedTextField(
            value = text,
            onValueChange = { t ->
                text = t
                val num = t.trim().replace(',', '.').toDoubleOrNull()
                onChange(if (num != null) d.copy(value = num, valueText = null) else d.copy(value = null, valueText = t.trim().ifEmpty { null }))
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.width(96.dp),
            colors = coachFieldColors(),
        )
        Spacer(Modifier.width(6.dp))
        Text(d.unit, style = NoopType.caption, color = Palette.textSecondary, modifier = Modifier.width(52.dp))
    }
}

private fun trimNum(v: Double): String =
    if (v == Math.floor(v) && kotlin.math.abs(v) < 1e7) v.toLong().toString()
    else String.format(Locale.US, "%.2f", v).trimEnd('0').trimEnd('.')
