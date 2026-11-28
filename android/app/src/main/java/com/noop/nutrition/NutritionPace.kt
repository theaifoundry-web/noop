package com.noop.nutrition

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Pure "am I on pace?" maths for the nutrition + water targets. No Android types, unit-tested on the JVM.
 *
 * The idea: across the waking day the target is spread evenly. At the start of the window you are expected
 * to have had nothing (everything is green); by the end of it you are expected to have reached the full
 * target. Anything between is linear. Being behind that line by more than a grace amount turns amber, then
 * red, so a glance tells you to go and drink (or eat) something.
 *
 * Food arrives in lumps (meals), so food metrics get a wider grace than water, which you can sip steadily.
 */
object NutritionPace {

    /** The waking window, as minutes after local midnight. Defaults 07:00 → 22:00. */
    data class Window(val startMinute: Int = 7 * 60, val endMinute: Int = 22 * 60) {
        /** A window that is empty or inverted is repaired to the default rather than dividing by zero. */
        fun sane(): Window =
            if (startMinute in 0 until 24 * 60 && endMinute in 1..24 * 60 && endMinute - startMinute >= 60) this
            else Window()
    }

    enum class Status {
        /** No target set — show neutral colours, judge nothing. */
        NO_TARGET,
        /** Target already reached (and, for AIM metrics, not blown past). */
        MET,
        /** Keeping up with the pace line. */
        ON_TRACK,
        /** A little behind the pace line. */
        SLIGHTLY_BEHIND,
        /** Clearly behind the pace line — the red state. */
        BEHIND,
        /** AIM metric finished well over target (e.g. calories > 110%). */
        OVER,
    }

    data class Result(
        val status: Status,
        /** What the pace line says you should have had by now. */
        val expected: Double,
        /** How far behind the pace line you are (0 when on or ahead of it). */
        val deficit: Double,
        /** Fraction of the target reached, uncapped (1.0 = target). */
        val progress: Double,
        /** Fraction of the waking window elapsed (where the pace marker sits on a bar). */
        val paceFraction: Double,
    )

    /** How much of the target may lag behind the pace line before it is amber / red. */
    fun graceFractions(metric: NutrientMetric): Pair<Double, Double> = when (metric) {
        NutrientMetric.WATER -> 0.08 to 0.16
        else -> 0.15 to 0.30
    }

    /** Over-target threshold for AIM metrics (calories, carbs, fat). */
    const val OVER_FACTOR = 1.10

    /**
     * Fraction of the waking window elapsed at [nowMinute] (minutes after local midnight).
     * [dayOffset] is the viewed day relative to today: negative = a past day (fully elapsed, 1.0),
     * positive = a future day (0.0), zero = today (linear inside the window).
     */
    fun elapsedFraction(nowMinute: Int, window: Window, dayOffset: Int = 0): Double {
        if (dayOffset < 0) return 1.0
        if (dayOffset > 0) return 0.0
        val w = window.sane()
        if (nowMinute <= w.startMinute) return 0.0
        if (nowMinute >= w.endMinute) return 1.0
        return (nowMinute - w.startMinute).toDouble() / (w.endMinute - w.startMinute).toDouble()
    }

    /** Judge [consumed] against [target] at [paceFraction] of the waking day. */
    fun evaluate(metric: NutrientMetric, consumed: Double, target: Double, paceFraction: Double): Result {
        val f = paceFraction.coerceIn(0.0, 1.0)
        if (target <= 0.0) {
            return Result(Status.NO_TARGET, 0.0, 0.0, 0.0, f)
        }
        val c = max(0.0, consumed)
        val expected = target * f
        val deficit = max(0.0, expected - c)
        val progress = c / target
        val (amberGrace, redGrace) = graceFractions(metric)
        val status = when {
            metric.kind == TargetKind.AIM && c > target * OVER_FACTOR -> Status.OVER
            c >= target -> Status.MET
            deficit <= target * amberGrace -> Status.ON_TRACK
            deficit <= target * redGrace -> Status.SLIGHTLY_BEHIND
            else -> Status.BEHIND
        }
        return Result(status, expected, deficit, progress, f)
    }

    /** A short, human line for a result — what the coloured chip under a bar says. */
    fun headline(metric: NutrientMetric, r: Result, consumed: Double, target: Double): String {
        val unit = metric.unit
        fun n(v: Double): String = formatAmount(metric, v)
        return when (r.status) {
            Status.NO_TARGET -> "No target set"
            Status.MET -> "Target reached"
            Status.OVER -> "Over by ${n(consumed - target)} $unit"
            Status.ON_TRACK ->
                if (r.paceFraction <= 0.0) "Day hasn't started — you're on track"
                else if (r.paceFraction >= 1.0) "${n(target - consumed)} $unit short of target"
                else "On track"
            Status.SLIGHTLY_BEHIND, Status.BEHIND ->
                if (metric == NutrientMetric.WATER) "Behind by ${n(r.deficit)} ml — have a glass now"
                else if (r.paceFraction >= 1.0) "${n(target - consumed)} $unit short of target"
                else "Behind pace by ${n(r.deficit)} $unit"
        }
    }

    /** Whole numbers for kcal / ml, one decimal for small gram values. */
    fun formatAmount(metric: NutrientMetric, v: Double): String = when (metric) {
        NutrientMetric.CALORIES, NutrientMetric.WATER -> v.roundToInt().toString()
        else -> if (v < 10) String.format(java.util.Locale.US, "%.1f", v) else v.roundToInt().toString()
    }

    /** Did a finished day meet its target? Null when no target is set. Used by the trend bars + streaks. */
    fun dayMet(metric: NutrientMetric, consumed: Double, target: Double): Boolean? {
        if (target <= 0.0) return null
        val s = evaluate(metric, consumed, target, 1.0).status
        return s == Status.MET || s == Status.ON_TRACK
    }
}
