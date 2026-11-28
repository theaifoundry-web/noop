package com.noop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.max

/**
 * Fork: small shared pieces for the breakdown and trend views (sleep score, body age, blood, scale,
 * stand-up test, weekly reports). Everything is plain Canvas so it needs no chart library.
 */

/** One factor in a breakdown. [impact] is signed: positive helps (green), negative hurts (amber). */
internal data class FactorRow(
    val label: String,
    val impact: Double,
    val valueText: String,
    val detail: String? = null,
    val muted: Boolean = false,
)

/**
 * A diverging bar per factor around a centre line: bars to the right help, bars to the left hurt.
 * Bar length is relative to the largest absolute impact in the list, so the biggest factor fills its side.
 */
@Composable
internal fun FactorBreakdown(rows: List<FactorRow>, modifier: Modifier = Modifier, helpsLabel: String = "Helps", hurtsLabel: String = "Holds back") {
    val maxAbs = rows.maxOfOrNull { abs(it.impact) }?.takeIf { it > 1e-9 } ?: 1.0
    val pos = Palette.statusPositive
    val neg = Palette.statusWarning
    val axis = Palette.hairlineStrong
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Text("◀ $hurtsLabel", style = NoopType.caption, color = neg, modifier = Modifier.weight(1f))
            Text("$helpsLabel ▶", style = NoopType.caption, color = pos)
        }
        rows.forEach { r ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(r.label, style = NoopType.subhead, color = if (r.muted) Palette.textTertiary else Palette.textPrimary, modifier = Modifier.weight(1f))
                    Text(r.valueText, style = NoopType.subhead, color = when {
                        r.muted -> Palette.textTertiary
                        r.impact > 0.0005 -> pos
                        r.impact < -0.0005 -> neg
                        else -> Palette.textSecondary
                    })
                }
                Canvas(Modifier.fillMaxWidth().height(12.dp)) {
                    val mid = size.width / 2f
                    val h = size.height
                    drawLine(axis, Offset(mid, 0f), Offset(mid, h), strokeWidth = 1.5f)
                    val frac = (abs(r.impact) / maxAbs).toFloat().coerceIn(0f, 1f)
                    val w = (mid - 2f) * frac
                    if (w > 0.5f) {
                        val c = (if (r.impact >= 0) pos else neg).copy(alpha = if (r.muted) 0.35f else 1f)
                        val left = if (r.impact >= 0) mid + 1f else mid - 1f - w
                        drawRoundRect(c, Offset(left, h * 0.15f), Size(w, h * 0.7f), CornerRadius(h * 0.35f, h * 0.35f))
                    }
                }
                r.detail?.let { Text(it, style = NoopType.caption, color = Palette.textTertiary) }
            }
        }
    }
}

/** A part of a whole (e.g. points earned per sleep-score component) drawn as one stacked bar out of [total]. */
internal data class StackPart(val label: String, val value: Double, val color: Color)

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun StackedScoreBar(parts: List<StackPart>, total: Double, modifier: Modifier = Modifier, height: Dp = 16.dp) {
    val track = Palette.surfaceInset
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Canvas(Modifier.fillMaxWidth().height(height)) {
            val h = size.height
            drawRoundRect(track, Offset.Zero, Size(size.width, h), CornerRadius(h / 2, h / 2))
            var x = 0f
            val t = if (total <= 0) 1.0 else total
            parts.forEach { p ->
                val w = (p.value / t).toFloat().coerceIn(0f, 1f) * size.width
                if (w > 0.5f) {
                    drawRect(p.color, Offset(x, 0f), Size(w, h))
                    x += w
                }
            }
        }
        // Legend
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            parts.forEach { p ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(p.color))
                    Spacer(Modifier.width(4.dp))
                    Text(p.label, style = NoopType.caption, color = Palette.textSecondary)
                }
            }
        }
    }
}

/** One line on a [TrendLines] chart. Null values leave a gap. */
internal data class TrendSeries(val label: String, val values: List<Double?>, val color: Color, val dashed: Boolean = false)

/**
 * A multi-line trend chart over the same x positions (one per entry in [xLabels]). Shows the first and
 * last x labels under the chart, dots on every point, and an optional dashed [reference] line.
 */
@Composable
internal fun TrendLines(
    series: List<TrendSeries>,
    xLabels: List<String>,
    modifier: Modifier = Modifier,
    height: Dp = 150.dp,
    reference: Double? = null,
    referenceLabel: String? = null,
    yFormat: (Double) -> String = { if (abs(it) >= 10) Math.round(it).toString() else String.format(java.util.Locale.US, "%.1f", it) },
) {
    val all = series.flatMap { s -> s.values.filterNotNull() } + listOfNotNull(reference)
    val grid = Palette.hairline
    val refCol = Palette.textTertiary
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (all.isEmpty()) {
            Text("Not enough data yet.", style = NoopType.caption, color = Palette.textTertiary)
            return@Column
        }
        var lo = all.minOrNull()!!
        var hi = all.maxOrNull()!!
        if (hi - lo < 1e-6) { lo -= 1.0; hi += 1.0 }
        val pad = (hi - lo) * 0.12
        lo -= pad; hi += pad
        Row {
            Text(yFormat(hi - pad), style = NoopType.caption, color = Palette.textTertiary, modifier = Modifier.weight(1f))
            series.forEach { s ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 10.dp)) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(s.color))
                    Spacer(Modifier.width(4.dp))
                    Text(s.label, style = NoopType.caption, color = Palette.textSecondary)
                }
            }
        }
        Canvas(Modifier.fillMaxWidth().height(height)) {
            val n = max(1, xLabels.size)
            fun xAt(i: Int): Float = if (n == 1) size.width / 2f else size.width * i / (n - 1).toFloat()
            fun yAt(v: Double): Float = (size.height * (1.0 - (v - lo) / (hi - lo))).toFloat()
            for (i in 0..3) {
                val gy = size.height * i / 3f
                drawLine(grid, Offset(0f, gy), Offset(size.width, gy), strokeWidth = 1f)
            }
            reference?.let { r ->
                val y = yAt(r)
                drawLine(refCol, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.5.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
            }
            series.forEach { s ->
                val path = Path()
                var pen = false
                s.values.forEachIndexed { i, v ->
                    if (v == null) { pen = false; return@forEachIndexed }
                    val x = xAt(i); val y = yAt(v)
                    if (!pen) { path.moveTo(x, y); pen = true } else path.lineTo(x, y)
                }
                drawPath(path, s.color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round,
                    pathEffect = if (s.dashed) PathEffect.dashPathEffect(floatArrayOf(8f, 6f)) else null))
                s.values.forEachIndexed { i, v ->
                    if (v != null) drawCircle(s.color, radius = 3.dp.toPx(), center = Offset(xAt(i), yAt(v)))
                }
            }
        }
        Row {
            Text(yFormat(lo + pad), style = NoopType.caption, color = Palette.textTertiary, modifier = Modifier.weight(1f))
            referenceLabel?.let { Text(it, style = NoopType.caption, color = Palette.textTertiary) }
        }
        if (xLabels.isNotEmpty()) {
            Row {
                Text(xLabels.first(), style = NoopType.caption, color = Palette.textTertiary, modifier = Modifier.weight(1f))
                if (xLabels.size > 1) Text(xLabels.last(), style = NoopType.caption, color = Palette.textTertiary)
            }
        }
    }
}

/** Red / amber / green status for "how recently did you upload". */
internal enum class Rag { GREEN, AMBER, RED }

@Composable
internal fun ragColor(r: Rag): Color = when (r) {
    Rag.GREEN -> Palette.statusPositive
    Rag.AMBER -> Palette.statusWarning
    Rag.RED -> Palette.statusCritical
}

@Composable
internal fun RagTag(r: Rag, text: String, modifier: Modifier = Modifier) {
    val c = ragColor(r)
    Row(
        modifier = modifier.clip(RoundedCornerShape(50)).background(c.copy(alpha = 0.16f)).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(c))
        Text(text, style = NoopType.caption, color = c)
    }
}
