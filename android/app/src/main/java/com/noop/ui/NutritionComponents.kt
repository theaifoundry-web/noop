package com.noop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.noop.nutrition.NutrientMetric
import com.noop.nutrition.NutritionPace
import kotlin.math.max
import kotlin.math.min

// Shared building blocks for the Nutrition, Water and Caffeine screens.

/** Colour for a pace status: green = fine, amber = slipping / over, red = behind. */
internal fun paceColor(status: NutritionPace.Status): Color = when (status) {
    NutritionPace.Status.MET, NutritionPace.Status.ON_TRACK -> Palette.statusPositive
    NutritionPace.Status.SLIGHTLY_BEHIND, NutritionPace.Status.OVER -> Palette.statusWarning
    NutritionPace.Status.BEHIND -> Palette.statusCritical
    NutritionPace.Status.NO_TARGET -> Palette.accent
}

/** Each metric's own identity colour (used where status isn't the point, e.g. trend lines, donut). */
internal fun metricColor(m: NutrientMetric): Color = when (m) {
    NutrientMetric.CALORIES -> Palette.metricAmber
    NutrientMetric.PROTEIN -> Palette.metricRose
    NutrientMetric.CARBS -> Palette.metricPurple
    NutrientMetric.FAT -> Palette.statusWarning
    NutrientMetric.FIBER -> Palette.statusPositive
    NutrientMetric.WATER -> Palette.metricCyan
}

/**
 * A progress bar with a "where you should be by now" tick. [progress] is fraction of target (can exceed 1),
 * [paceFraction] is where the tick sits (0..1).
 */
@Composable
internal fun PaceBar(
    progress: Double,
    paceFraction: Double,
    color: Color,
    modifier: Modifier = Modifier,
    height: Dp = 10.dp,
    showPaceTick: Boolean = true,
) {
    val track = Palette.surfaceInset
    val tick = Palette.textPrimary
    Canvas(modifier.fillMaxWidth().height(height + 6.dp)) {
        val barH = height.toPx()
        val top = (size.height - barH) / 2f
        val r = CornerRadius(barH / 2f, barH / 2f)
        drawRoundRect(track, Offset(0f, top), Size(size.width, barH), r)
        val p = progress.coerceIn(0.0, 1.0).toFloat()
        if (p > 0f) drawRoundRect(color, Offset(0f, top), Size(max(barH, size.width * p), barH), r)
        if (showPaceTick && paceFraction > 0.0 && paceFraction < 1.0) {
            val x = (size.width * paceFraction.toFloat()).coerceIn(2f, size.width - 2f)
            drawLine(tick.copy(alpha = 0.85f), Offset(x, 0f), Offset(x, size.height), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
        }
    }
}

@Composable
internal fun StatusChip(text: String, color: Color, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.16f))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(color))
        Text(text, style = NoopType.caption, color = color)
    }
}

/**
 * Cumulative intake through the day (step line) against the pace line (dashed) from [startSec] (0) to
 * [endSec] (target). Points are (epochSec, cumulative). [nowSec] draws a "now" marker when inside the axis.
 */
@Composable
internal fun IntradayPaceChart(
    points: List<Pair<Long, Double>>,
    startSec: Long,
    endSec: Long,
    target: Double,
    nowSec: Long?,
    lineColor: Color,
    modifier: Modifier = Modifier,
) {
    val grid = Palette.hairline
    val paceCol = Palette.textTertiary
    val nowCol = Palette.textSecondary
    Canvas(modifier.fillMaxWidth().height(140.dp)) {
        if (endSec <= startSec) return@Canvas
        val maxY = max(target, points.maxOfOrNull { it.second } ?: 0.0).let { if (it <= 0.0) 1.0 else it * 1.08 }
        fun x(t: Long): Float = ((t - startSec).toFloat() / (endSec - startSec).toFloat()).coerceIn(0f, 1f) * size.width
        fun y(v: Double): Float = size.height - (v / maxY).toFloat().coerceIn(0f, 1f) * size.height
        // grid
        for (i in 1..3) {
            val gy = size.height * i / 4f
            drawLine(grid, Offset(0f, gy), Offset(size.width, gy), strokeWidth = 1f)
        }
        // target line + pace diagonal
        if (target > 0) {
            drawLine(paceCol.copy(alpha = 0.5f), Offset(0f, y(target)), Offset(size.width, y(target)), strokeWidth = 1.dp.toPx())
            drawLine(
                paceCol, Offset(0f, y(0.0)), Offset(size.width, y(target)),
                strokeWidth = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)),
            )
        }
        // step line of cumulative intake
        val path = Path()
        var cum = 0.0
        path.moveTo(0f, y(0.0))
        val sorted = points.sortedBy { it.first }
        for ((t, v) in sorted) {
            val px = x(t)
            path.lineTo(px, y(cum))
            cum = v
            path.lineTo(px, y(cum))
        }
        val endX = if (nowSec != null) x(min(nowSec, endSec)) else size.width
        path.lineTo(max(endX, sorted.lastOrNull()?.let { x(it.first) } ?: 0f), y(cum))
        drawPath(path, lineColor, style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round))
        if (nowSec != null && nowSec in startSec..endSec) {
            val nx = x(nowSec)
            drawLine(nowCol.copy(alpha = 0.6f), Offset(nx, 0f), Offset(nx, size.height), strokeWidth = 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 6f)))
            drawCircle(lineColor, radius = 4.dp.toPx(), center = Offset(nx, y(cum)))
        }
    }
}

/**
 * Daily (or weekly) bars against a target line. [colors] lets the caller colour each bar (green = met,
 * red = missed, neutral when no target). Empty values draw a faint stub so gaps read as "nothing logged".
 */
@Composable
internal fun TargetBarChart(
    values: List<Double>,
    colors: List<Color>,
    target: Double,
    modifier: Modifier = Modifier,
    height: Dp = 160.dp,
) {
    val grid = Palette.hairline
    val targetCol = Palette.textSecondary
    val stub = Palette.surfaceInset
    Canvas(modifier.fillMaxWidth().height(height)) {
        if (values.isEmpty()) return@Canvas
        val maxY = max(target, values.maxOrNull() ?: 0.0).let { if (it <= 0.0) 1.0 else it * 1.1 }
        for (i in 1..3) {
            val gy = size.height * i / 4f
            drawLine(grid, Offset(0f, gy), Offset(size.width, gy), strokeWidth = 1f)
        }
        val n = values.size
        val slot = size.width / n
        val barW = (slot * if (n > 60) 0.9f else 0.68f).coerceAtLeast(1f)
        values.forEachIndexed { i, v ->
            val left = i * slot + (slot - barW) / 2f
            if (v <= 0.0) {
                drawRoundRect(stub, Offset(left, size.height - 3.dp.toPx()), Size(barW, 3.dp.toPx()), CornerRadius(2f, 2f))
            } else {
                val h = (v / maxY).toFloat().coerceIn(0f, 1f) * size.height
                drawRoundRect(colors.getOrElse(i) { Palette.accent }, Offset(left, size.height - h), Size(barW, h),
                    CornerRadius(min(barW / 2f, 6.dp.toPx()), min(barW / 2f, 6.dp.toPx())))
            }
        }
        if (target > 0) {
            val ty = size.height - (target / maxY).toFloat() * size.height
            drawLine(targetCol, Offset(0f, ty), Offset(size.width, ty), strokeWidth = 1.5.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
        }
    }
}

/** Calories-from-macros donut (protein & carbs 4 kcal/g, fat 9 kcal/g). */
@Composable
internal fun MacroDonut(proteinG: Double, carbsG: Double, fatG: Double, modifier: Modifier = Modifier) {
    val p = proteinG * 4; val c = carbsG * 4; val f = fatG * 9
    val total = p + c + f
    val track = Palette.surfaceInset
    val cols = listOf(metricColor(NutrientMetric.PROTEIN), metricColor(NutrientMetric.CARBS), metricColor(NutrientMetric.FAT))
    Canvas(modifier.size(112.dp).semantics { contentDescription = "Macro split" }) {
        val stroke = 16.dp.toPx()
        val inset = stroke / 2f
        val arcSize = Size(size.width - stroke, size.height - stroke)
        drawArc(track, 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(stroke))
        if (total <= 0) return@Canvas
        var start = -90f
        listOf(p, c, f).forEachIndexed { i, v ->
            val sweep = (v / total * 360.0).toFloat()
            if (sweep > 0.5f) drawArc(cols[i], start, sweep - 1.5f, false, Offset(inset, inset), arcSize, style = Stroke(stroke))
            start += sweep
        }
    }
}

/** Simple number entry dialog (targets, custom water, etc.). */
@Composable
internal fun NumberEntryDialog(
    title: String,
    message: String?,
    initial: String,
    unit: String,
    onDismiss: () -> Unit,
    onConfirm: (Double) -> Unit,
    min: Double = 0.0,
    max: Double = 100000.0,
    allowDecimal: Boolean = false,
) {
    var text by remember { mutableStateOf(initial) }
    val value = text.trim().replace(',', '.').toDoubleOrNull()
    val valid = value != null && value.isFinite() && value >= min && value <= max
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.surfaceRaised,
        title = { Text(title, style = NoopType.headline, color = Palette.textPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (message != null) Text(message, style = NoopType.subhead, color = Palette.textSecondary)
                OutlinedTextField(
                    value = text,
                    onValueChange = { s -> text = s.filter { it.isDigit() || (allowDecimal && (it == '.' || it == ',')) }.take(7) },
                    singleLine = true,
                    suffix = { Text(unit, style = NoopType.body, color = Palette.textSecondary) },
                    keyboardOptions = KeyboardOptions(keyboardType = if (allowDecimal) KeyboardType.Decimal else KeyboardType.Number),
                    isError = text.isNotBlank() && !valid,
                    textStyle = NoopType.bodyNumber.copy(color = Palette.textPrimary),
                )
                if (text.isNotBlank() && !valid) {
                    Text("Enter a number from ${min.toInt()} to ${max.toInt()}", style = NoopType.caption, color = Palette.statusCritical)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = { value?.let(onConfirm) }) { Text("Save", color = if (valid) Palette.accent else Palette.textTertiary) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = Palette.textSecondary) } },
    )
}

/** A small, centred empty-state line. */
@Composable
internal fun EmptyLine(text: String, modifier: Modifier = Modifier) {
    Text(text, style = NoopType.subhead, color = Palette.textTertiary, textAlign = TextAlign.Center, modifier = modifier.fillMaxWidth().padding(vertical = 8.dp))
}
