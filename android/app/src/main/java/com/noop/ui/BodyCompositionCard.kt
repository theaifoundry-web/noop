package com.noop.ui

import androidx.compose.foundation.layout.fillMaxWidth

import androidx.compose.foundation.shape.RoundedCornerShape

import androidx.compose.ui.draw.clip

import androidx.compose.foundation.background

import androidx.compose.foundation.rememberScrollState

import androidx.compose.foundation.horizontalScroll

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.noop.analytics.BodyExtras
import com.noop.analytics.MarkerCatalog
import com.noop.analytics.PhenoAge
import com.noop.data.LabMarkerRow
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private val SCALE_CHART_KEYS = listOf("weight", "body_fat", "muscle_mass", "lean_mass", "body_water", "visceral_fat", "bmr", "bone_mass", "protein_pct", "subcutaneous_fat", "metabolic_age", "bmi")

/**
 * Fork: smart-scale trends. A weekly-upload tag (green up to 7 days, amber 8–14, red after that), the
 * latest numbers with the change since the previous report, and a chart per metric by date.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BodyCompositionCard(markers: List<LabMarkerRow>) {
    val now = System.currentTimeMillis() / 1000L
    val scaleKeys = SCALE_CHART_KEYS.toSet()
    val scale = markers.filter { it.markerKey in scaleKeys && it.value != null }
    val lastScale = markers.filter { it.source.startsWith("ai-scale") }.maxOfOrNull { it.takenAt }
        ?: scale.filter { it.markerKey == "body_fat" || it.markerKey == "visceral_fat" }.maxOfOrNull { it.takenAt }
    val status = BodyExtras.scaleStatus(lastScale, now)
    val rag = when (status) { 0 -> Rag.GREEN; 1 -> Rag.AMBER; else -> Rag.RED }
    var chartKey by rememberSaveable { mutableStateOf("weight") }

    NoopCard(padding = 18.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Overline("Body composition")
                Spacer(Modifier.weight(1f))
                val days = lastScale?.let { ((now - it) / 86_400L).toInt() }
                RagTag(rag, when {
                    days == null -> "No report yet"
                    status == 0 -> "Up to date"
                    status == 1 -> "Due · $days days"
                    else -> "Overdue · $days days"
                })
            }
            Text(
                when (status) {
                    0 -> "Weekly smart-scale report is in. Next one due ${lastScale?.let { dateLabel(it + 7 * 86_400L) } ?: "in a week"}."
                    1 -> "It's been over a week since your last smart-scale report. Weigh in (same time of day, before eating) and upload it."
                    else -> if (lastScale == null) "Upload your smart-scale report once a week, same time of day, before eating, for clean trends."
                        else "Over two weeks since your last smart-scale report. Body-composition factors in your Fitness Age stop counting after 60 days."
                },
                style = NoopType.caption, color = Palette.textTertiary,
            )
            if (scale.isEmpty()) return@Column
            // Latest values with change since the previous reading.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SCALE_CHART_KEYS.forEach { k ->
                    val rs = scale.filter { it.markerKey == k }.sortedBy { it.takenAt }
                    val last = rs.lastOrNull() ?: return@forEach
                    val prev = rs.dropLast(1).lastOrNull()
                    Column(Modifier.padding(end = 4.dp)) {
                        Text(MarkerCatalog.definition(k)?.displayName ?: k, style = NoopType.caption, color = if (k == chartKey) Palette.accent else Palette.textTertiary,
                            modifier = Modifier.clickable { chartKey = k })
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text("${fmt(last.value!!)} ${last.unit}", style = NoopType.headline, color = Palette.textPrimary,
                                modifier = Modifier.clickable { chartKey = k })
                            prev?.value?.let { p ->
                                val d = last.value!! - p
                                if (kotlin.math.abs(d) > 1e-6) {
                                    Spacer(Modifier.width(4.dp))
                                    Text((if (d > 0) "▲" else "▼") + fmt(kotlin.math.abs(d)), style = NoopType.caption, color = Palette.textSecondary)
                                }
                            }
                        }
                    }
                }
            }
            // Fork: an explicit metric picker for the chart (tapping a number above still works too).
            val available = SCALE_CHART_KEYS.filter { k -> scale.any { it.markerKey == k } }
            if (chartKey !in available && available.isNotEmpty()) chartKey = available.first()
            Text("Chart", style = NoopType.caption, color = Palette.textTertiary)
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                available.forEach { k ->
                    val sel = k == chartKey
                    Text(
                        MarkerCatalog.definition(k)?.displayName ?: k,
                        style = NoopType.subhead,
                        color = if (sel) androidx.compose.ui.graphics.Color.White else Palette.textSecondary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (sel) Palette.accent else Palette.surfaceRaised)
                            .clickable { chartKey = k }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
            val series = scale.filter { it.markerKey == chartKey }.sortedBy { it.takenAt }.takeLast(26)
            val chartName = MarkerCatalog.definition(chartKey)?.displayName ?: chartKey
            if (series.size == 1) {
                // Fork: one report draws a lone dot with the same date printed twice, which reads as a broken
                // chart. Say plainly what's there and when the line starts instead.
                Text("$chartName: one report so far (${dateLabel(series[0].takenAt)}). The trend line starts with your next report.",
                    style = NoopType.subhead, color = Palette.textSecondary)
            } else if (series.size >= 2) {
                Text("$chartName by date", style = NoopType.subhead, color = Palette.textSecondary)
                TrendLines(
                    series = listOf(TrendSeries(chartName, series.map { it.value }, Palette.metricCyan)),
                    xLabels = series.map { dateLabel(it.takenAt) },
                    height = 140.dp,
                )
                // Small table: date → value, newest first.
                series.takeLast(6).reversed().forEach { r ->
                    Row {
                        Text(dateLabel(r.takenAt), style = NoopType.caption, color = Palette.textTertiary, modifier = Modifier.weight(1f))
                        Text("${fmt(r.value!!)} ${r.unit}", style = NoopType.caption, color = Palette.textSecondary)
                    }
                }
            }
        }
    }
}

/** Fork: blood age (PhenoAge) from the latest full panel, or what's missing to get one. */
@Composable
internal fun BloodAgeCard(markers: List<LabMarkerRow>, ageYears: Int, heightCm: Double?, sex: String) {
    val now = System.currentTimeMillis() / 1000L
    // Fork: fold lab spellings and units first (custom "serum_creatinine" etc. count as creatinine).
    val x = BodyExtras.fromRows(com.noop.analytics.BodyExtrasLoader.normalise(markers), now, heightCm, sex.lowercase(Locale.US) == "female", ageYears.toDouble())
    val hasBlood = markers.any { com.noop.analytics.LabMarkerCategory.fromRaw(it.category) == com.noop.analytics.LabMarkerCategory.BLOOD_PANEL }
    if (!hasBlood && x.phenoAge == null) return
    NoopCard(padding = 18.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Overline("Blood age")
            val p = x.phenoAge
            if (p != null) {
                val diff = p - ageYears
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("${p.roundToInt()}", style = NoopType.number(34f), color = Palette.textPrimary)
                    Spacer(Modifier.width(8.dp))
                    Text(when {
                        diff <= -1 -> "${(-diff).roundToInt()} years younger than your age"
                        diff >= 1 -> "${diff.roundToInt()} years older than your age"
                        else -> "about your age"
                    }, style = NoopType.subhead, color = if (diff <= 0) Palette.statusPositive else Palette.statusWarning,
                        modifier = Modifier.padding(bottom = 6.dp))
                }
                Text("From your blood test of ${x.bloodTakenAt?.let { dateLabel(it) } ?: "—"}. Phenotypic Age (Levine 2018) combines nine routine " +
                    "markers into the age at which an average person has the same risk profile. Each year above your age carried about 9% " +
                    "higher mortality in the original study. It counts in your Fitness Age at 60% (some overlap with what the band measures) and " +
                    "fades out between 6 and 18 months after the test.", style = NoopType.caption, color = Palette.textTertiary)
            } else if (x.phenoMissing.isEmpty()) {
                Text("All nine markers are there, but they're more than 3 months apart, or one value looks out of range " +
                    "(usually a unit mix-up). Open the markers below and check the units.",
                    style = NoopType.subhead, color = Palette.textSecondary)
            } else {
                Text("Found ${9 - x.phenoMissing.size} of the 9 markers. Still needed from one blood test (within 3 months of each other): " +
                    x.phenoMissing.joinToString(", ") { MarkerCatalog.definition(it)?.displayName ?: it } + ".",
                    style = NoopType.subhead, color = Palette.textSecondary)
                Text("Ask for a full blood count, CRP, albumin, ALP, creatinine and fasting glucose. Your other blood values are saved and charted either way.",
                    style = NoopType.caption, color = Palette.textTertiary)
            }
        }
    }
}

private fun fmt(v: Double): String = if (kotlin.math.abs(v) >= 100) v.roundToInt().toString() else String.format(Locale.US, "%.1f", v)

private val DATE_FMT = DateTimeFormatter.ofPattern("d MMM yy", Locale.getDefault())
private fun dateLabel(ts: Long): String = Instant.ofEpochSecond(ts).atZone(ZoneId.systemDefault()).toLocalDate().format(DATE_FMT)

