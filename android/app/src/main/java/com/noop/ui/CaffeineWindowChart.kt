package com.noop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.noop.nutrition.CaffeineWindow
import com.noop.nutrition.NutritionStore
import java.time.Instant
import kotlin.math.ceil
import kotlin.math.max

/** Fork: three clearly different colours for the caffeine day. */
internal val CAFFEINE_BUFFER = Color(0xFFF2B33D)   // amber: wake-up buffer, wait
internal val CAFFEINE_OK = Color(0xFF22C59A)       // teal-green: caffeine window
internal val CAFFEINE_STOP = Color(0xFFEF6F86)     // coral-pink: no caffeine

/**
 * Fork: the caffeine day as one chart. Top: the estimated caffeine in your body over the day (mg, with the
 * bedtime limit as a dashed line). Bottom: a wake → bed bar in three colours (wait, coffee OK, no caffeine)
 * with clock times under it. The no-caffeine stretch is outlined across the whole chart. With nothing logged
 * yet it previews one standard coffee at the start of the window, so you can see how it decays by bedtime.
 */
@OptIn(ExperimentalTextApi::class)
@Composable
internal fun CaffeineWindowChart(plan: CaffeineWindow.Plan, now: Long, intakes: List<CaffeineWindow.Intake>) {
    val start = plan.wakeEpochSec
    val end = plan.bedEpochSec
    if (end <= start) return
    val logged = intakes.filter { it.atEpochSec in (start - 6 * 3600L)..end }
    val preview = logged.isEmpty()
    val doses = if (preview) listOf(CaffeineWindow.Intake(plan.windowStartEpochSec, CaffeineWindow.STANDARD_CUP_MG)) else logged
    val curve = remember(plan, intakes) { CaffeineWindow.curve(doses, start, end, plan.halfLifeHours, CaffeineWindow.STANDARD_CUP_MG, stepMin = 5) }
    val tm = rememberTextMeasurer()
    val axisCol = Palette.textTertiary
    val curveCol = Palette.textPrimary
    val gridCol = Palette.hairline
    val nowCol = Palette.textPrimary
    val labelStyle = TextStyle(fontSize = 10.sp, color = axisCol)
    val zone = NutritionStore.zone()

    Canvas(Modifier.fillMaxWidth().height(210.dp)) {
        val left = 40.dp.toPx()
        val right = size.width - 4.dp.toPx()
        val w = right - left
        val labelsH = 16.dp.toPx()
        val barH = 14.dp.toPx()
        val barTop = size.height - labelsH - 6.dp.toPx() - barH
        val plotTop = 10.dp.toPx()
        val plotBottom = barTop - 10.dp.toPx()
        fun x(t: Long): Float = left + ((t - start).toFloat() / (end - start)).coerceIn(0f, 1f) * w

        // Y scale in round 100 mg steps (at least 0–300 mg).
        val peak = curve.maxOfOrNull { it.second } ?: 0.0
        val maxY = max(300.0, ceil(peak * 1.15 / 100.0) * 100.0)
        val step = if (maxY <= 400) 100.0 else ceil(maxY / 4 / 100.0) * 100.0
        fun y(v: Double): Float = plotBottom - (v / maxY).toFloat().coerceIn(0f, 1f) * (plotBottom - plotTop)
        var tick = 0.0
        while (tick <= maxY + 1e-6) {
            val yy = y(tick)
            drawLine(gridCol, Offset(left, yy), Offset(right, yy), strokeWidth = 1f)
            val txt = tm.measure("${tick.toInt()} mg", labelStyle)
            drawText(txt, topLeft = Offset(0f, yy - txt.size.height / 2f))
            tick += step
        }

        // No-caffeine stretch: soft tint + dashed outline from cut-off to bed, over plot and bar.
        val cut = plan.cutoffEpochSec ?: plan.windowStartEpochSec
        val cx = x(max(cut, plan.windowStartEpochSec))
        drawRect(CAFFEINE_STOP.copy(alpha = 0.08f), Offset(cx, plotTop - 4.dp.toPx()), Size(right - cx, barTop + barH - plotTop + 8.dp.toPx()))
        drawRoundRect(CAFFEINE_STOP.copy(alpha = 0.7f), Offset(cx, plotTop - 4.dp.toPx()), Size(right - cx, barTop + barH - plotTop + 8.dp.toPx()),
            CornerRadius(8.dp.toPx()), style = Stroke(1.2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f))))

        // Bedtime limit.
        val sy = y(plan.sleepSafeMg)
        drawLine(axisCol, Offset(left, sy), Offset(right, sy), strokeWidth = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
        val limTxt = tm.measure("Bedtime limit ${plan.sleepSafeMg.toInt()} mg", labelStyle)
        drawText(limTxt, topLeft = Offset(right - limTxt.size.width - 4.dp.toPx(), sy - limTxt.size.height - 2.dp.toPx()))

        // Caffeine curve with a fading fill.
        if (curve.size > 1) {
            val path = Path()
            curve.forEachIndexed { i, (t, v) -> if (i == 0) path.moveTo(x(t), y(v)) else path.lineTo(x(t), y(v)) }
            val fill = Path().apply { addPath(path); lineTo(x(curve.last().first), plotBottom); lineTo(x(curve.first().first), plotBottom); close() }
            drawPath(fill, Brush.verticalGradient(listOf(curveCol.copy(alpha = 0.28f), curveCol.copy(alpha = 0.02f)), startY = plotTop, endY = plotBottom))
            drawPath(path, curveCol.copy(alpha = if (preview) 0.55f else 0.9f), style = Stroke(
                width = 2.dp.toPx(), cap = StrokeCap.Round,
                pathEffect = if (preview) PathEffect.dashPathEffect(floatArrayOf(10f, 6f)) else null))
        }

        // Now: a dot on the curve and a thin line.
        if (now in start..end) {
            val nx = x(now)
            val level = CaffeineWindow.curve(doses, now - 60, now, plan.halfLifeHours, CaffeineWindow.STANDARD_CUP_MG, stepMin = 1).lastOrNull()?.second ?: 0.0
            drawLine(nowCol.copy(alpha = 0.5f), Offset(nx, plotTop), Offset(nx, barTop + barH), strokeWidth = 1.dp.toPx())
            drawCircle(Color.White, 5.dp.toPx(), Offset(nx, y(level)))
            drawCircle(nowCol, 5.dp.toPx(), Offset(nx, y(level)), style = Stroke(2.dp.toPx()))
        }

        // Three-colour bar with small gaps.
        val gap = 3.dp.toPx()
        val r = CornerRadius(barH / 2f, barH / 2f)
        val ws = x(plan.windowStartEpochSec)
        fun seg(a: Float, b: Float, c: Color) { if (b - a > gap) drawRoundRect(c, Offset(a, barTop), Size(b - a, barH), r) }
        seg(left, ws - gap / 2, CAFFEINE_BUFFER)
        seg(ws + gap / 2, cx - gap / 2, CAFFEINE_OK)
        seg(cx + gap / 2, right, CAFFEINE_STOP)
        // Drinks you logged: small markers on the bar.
        logged.filter { it.atEpochSec in start..end }.forEach { i ->
            drawCircle(Color.White, 4.dp.toPx(), Offset(x(i.atEpochSec), barTop + barH / 2f))
            drawCircle(curveCol, 4.dp.toPx(), Offset(x(i.atEpochSec), barTop + barH / 2f), style = Stroke(1.5.dp.toPx()))
        }

        // Clock labels: wake, every few hours on the hour, bed. Skip any that would overlap.
        val labelY = barTop + barH + 4.dp.toPx()
        val placed = ArrayList<ClosedFloatingPointRange<Float>>()
        fun label(t: Long, text: String, bold: Boolean = false, anchor: Float = 0.5f) {
            val m = tm.measure(text, if (bold) labelStyle.copy(color = Palette.textSecondary) else labelStyle)
            val lx = (x(t) - m.size.width * anchor).coerceIn(left - 4.dp.toPx(), right - m.size.width)
            val range = lx - 4f..lx + m.size.width + 4f
            if (placed.any { it.start < range.endInclusive && range.start < it.endInclusive }) return
            placed += range
            drawText(m, topLeft = Offset(lx, labelY))
        }
        label(start, "☀ " + clockOf(start), bold = true, anchor = 0f)
        label(end, "☾ " + clockOf(end), bold = true, anchor = 1f)
        label(plan.windowStartEpochSec, clockOf(plan.windowStartEpochSec))
        plan.cutoffEpochSec?.let { label(it, clockOf(it)) }
        val spanH = (end - start) / 3600.0
        val every = if (spanH > 14) 4 else 3
        var h = Instant.ofEpochSecond(start).atZone(zone).withMinute(0).withSecond(0).plusHours(1)
        while (h.toEpochSecond() < end) {
            if (h.hour % every == 0) label(h.toEpochSecond(), clockOf(h.toEpochSecond()))
            h = h.plusHours(1)
        }
    }
    // Legend.
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        LegendSwatch(CAFFEINE_BUFFER, "Wait")
        LegendSwatch(CAFFEINE_OK, "Caffeine OK")
        LegendSwatch(CAFFEINE_STOP, "No caffeine")
    }
    Text(
        if (preview) "Dashed curve: how one ${CaffeineWindow.STANDARD_CUP_MG.toInt()} mg coffee at ${clockOf(plan.windowStartEpochSec)} would wear off. Log a drink to see your real level."
        else "Curve: estimated caffeine in your body from the drinks you logged.",
        style = NoopType.caption, color = Palette.textTertiary,
    )
}

@Composable
private fun LegendSwatch(c: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(width = 14.dp, height = 8.dp).clip(RoundedCornerShape(4.dp)).background(c))
        Spacer(Modifier.width(6.dp))
        Text(text, style = NoopType.caption, color = Palette.textSecondary)
    }
}
