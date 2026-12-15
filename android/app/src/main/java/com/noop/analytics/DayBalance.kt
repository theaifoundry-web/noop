package com.noop.analytics

import com.noop.data.GravitySample

/*
 * DayBalance.kt — Fork (Android-only): how a day splits into ASLEEP, STILL and MOVING, from the wrist.
 *
 * WHY THESE THREE AND NOT SIT / STAND / LIE. A wrist-worn accelerometer cannot reliably tell sitting from
 * standing still: the forearm hangs or rests the same way in both. In free-living validation a wrist
 * classifier got roughly a third of true standing minutes wrong, most of them called sitting (Ellis et al.,
 * Med Sci Sports Exerc 2016;48(5):933-940). When sitting and standing are pooled into one class the wrist does
 * much better (about 89% per-minute agreement for sit/stand, 97% for sleep; Willetts et al., Sci Rep
 * 2018;8:7961). And lying awake in bed looks like sitting on a sofa. So this reports only the split the
 * wrist can support: ASLEEP (NOOP's detected sleep), STILL (awake, not walking around: sitting, standing
 * still or lying awake, which it does not tell apart) and MOVING (walking-level motion or more).
 *
 * THE SIGNAL. "Moving" is the inactivity reminder's own test ([SedentaryDetector]): the per-record gravity
 * delta ([WorkoutDetector.activitySeries]) smoothed over 4 minutes ([SedentaryDetector.DEFAULT_SMOOTH_WINDOW_S])
 * and compared with [SedentaryDetector.DEFAULT_MOVE_THRESHOLD_G]. Typing and reaching average out below it,
 * sustained walking crosses it. Reusing it means the card and the "time to move" buzz cannot disagree about
 * whether the wearer was sitting still.
 *
 * HONESTY. Each gravity record covers the time until the next one, but never more than
 * [MAX_CREDIT_GAP_S]: a longer hole is NOT MEASURED, never guessed. The WHOOP 4.0 offloads motion in clumps
 * with dropouts (#28, #345), so [coverage] (measured awake time over awake time) is part of the result, and
 * [enoughData] is false below [MIN_COVERAGE]: the caller must then show "not enough data", not the numbers.
 *
 * Pure: no I/O, no clock. All times are unix seconds.
 */

/** One sleep span to leave out of the awake day, unix seconds, [start] inclusive to [end]. */
data class SleepSpan(val start: Long, val end: Long)

/**
 * The day's split. [sleepS] + [stillS] + [movingS] + [unmeasuredS] == [windowS] exactly.
 */
data class DayBalance(
    /** Seconds in the window (a full day, or midnight to now for today). */
    val windowS: Long,
    /** Seconds inside detected sleep. */
    val sleepS: Long,
    /** Awake seconds with no walking-level motion: sitting, standing still or lying awake. */
    val stillS: Long,
    /** Awake seconds with walking-level motion or more. */
    val movingS: Long,
    /** Awake seconds the band sent no motion for (strap off, out of range, or not yet synced). */
    val unmeasuredS: Long,
    /** The longest unbroken still stretch, seconds. */
    val longestStillS: Long,
    /** Still stretches of at least [DayBalanceEngine.LONG_STILL_S] (30 min). */
    val longStillStretches: Int,
) {
    /** Awake seconds in the window. */
    val awakeS: Long get() = windowS - sleepS

    /** Share of awake time that was measured, 0..1. */
    val coverage: Double get() = if (awakeS <= 0) 0.0 else (stillS + movingS).toDouble() / awakeS

    /** Share of MEASURED awake time spent still, 0..1. */
    val stillShare: Double get() = if (stillS + movingS <= 0) 0.0 else stillS.toDouble() / (stillS + movingS)

    /** True when enough of the awake day was measured for the split to mean something. */
    val enoughData: Boolean
        get() = awakeS >= DayBalanceEngine.MIN_AWAKE_S && coverage >= DayBalanceEngine.MIN_COVERAGE
}

object DayBalanceEngine {
    /** The longest gap one gravity record may cover. Beyond it the time is not measured. */
    const val MAX_CREDIT_GAP_S: Long = 120L

    /** Moving shorter than this does not break a still stretch (a reach for the kettle is not a break). */
    const val MIN_BREAK_S: Long = 60L

    /** A hole in the data longer than this ends a still stretch: we cannot say it continued. */
    const val MAX_STILL_BRIDGE_S: Long = 10 * 60L

    /** A "long" still stretch, the 30-minute mark sedentary-break research and guidance use. */
    const val LONG_STILL_S: Long = 30 * 60L

    /** Below this share of awake time measured, the split is withheld. */
    const val MIN_COVERAGE: Double = 0.6

    /** Below this much awake time (e.g. just after midnight) there is nothing to report yet. */
    const val MIN_AWAKE_S: Long = 30 * 60L

    /**
     * Split [from, to) into asleep / still / moving / not measured.
     *
     * @param gravity the strap's gravity records; any order, out-of-window rows are ignored.
     * @param sleep detected sleep spans; any order, may overlap each other or the window edges.
     */
    fun compute(
        gravity: List<GravitySample>,
        sleep: List<SleepSpan>,
        from: Long,
        to: Long,
        moveThresholdG: Double = SedentaryDetector.DEFAULT_MOVE_THRESHOLD_G,
        smoothWindowS: Double = SedentaryDetector.DEFAULT_SMOOTH_WINDOW_S,
    ): DayBalance {
        val windowS = (to - from).coerceAtLeast(0L)
        if (windowS == 0L) return DayBalance(0, 0, 0, 0, 0, 0, 0)

        // Sleep, clipped to the window, sorted and merged.
        val spans = sleep.map { SleepSpan(maxOf(it.start, from), minOf(it.end, to)) }
            .filter { it.end > it.start }.sortedBy { it.start }
        val merged = ArrayList<SleepSpan>()
        for (s in spans) {
            val last = merged.lastOrNull()
            if (last != null && s.start <= last.end) merged[merged.size - 1] = SleepSpan(last.start, maxOf(last.end, s.end))
            else merged.add(s)
        }
        val sleepS = merged.sumOf { it.end - it.start }

        /** Awake (non-sleep) seconds inside [a, b). */
        fun awake(a: Long, b: Long): Long {
            if (b <= a) return 0L
            var slept = 0L
            for (s in merged) {
                val lo = maxOf(a, s.start)
                val hi = minOf(b, s.end)
                if (hi > lo) slept += hi - lo
            }
            return (b - a - slept).coerceAtLeast(0L)
        }

        val rows = gravity.filter { it.ts in from until to }.sortedBy { it.ts }
            .distinctBy { it.ts }
        var stillS = 0L
        var movingS = 0L

        // Still-stretch tracking over the credited segments, in time order.
        var longest = 0L
        var longCount = 0
        var stretch = 0L          // still seconds in the current stretch
        var pendingMove = 0L      // moving seconds since the stretch's last still second
        var lastEnd = Long.MIN_VALUE
        fun closeStretch() {
            if (stretch > longest) longest = stretch
            if (stretch >= LONG_STILL_S) longCount++
            stretch = 0L
            pendingMove = 0L
        }

        if (rows.isNotEmpty()) {
            // The first record after a hole is compared with one from before it, so its "change" is the
            // wrist's drift over the whole hole, not motion. Zero it rather than let it read as walking.
            val motion = WorkoutDetector.activitySeries(rows).mapIndexed { i, p ->
                if (i > 0 && p.ts - rows[i - 1].ts > MAX_CREDIT_GAP_S) p.copy(intensity = 0.0) else p
            }
            val smoothed = WorkoutDetector.smoothedIntensity(motion, smoothWindowS)
            for (i in motion.indices) {
                val start = motion[i].ts
                val next = if (i + 1 < motion.size) motion[i + 1].ts else to
                val end = minOf(next, start + MAX_CREDIT_GAP_S, to)
                val secs = awake(start, end)
                // A hole (unmeasured time or sleep) longer than the bridge ends the stretch.
                if (lastEnd != Long.MIN_VALUE && start - lastEnd > MAX_STILL_BRIDGE_S) closeStretch()
                if (secs < end - start) closeStretch()   // sleep inside this segment
                val moving = smoothed[i] > moveThresholdG
                if (moving) {
                    movingS += secs
                    pendingMove += secs
                    if (pendingMove >= MIN_BREAK_S) closeStretch()
                } else {
                    stillS += secs
                    // A brief move inside a stretch does not break it, and is not still time either.
                    stretch += secs
                    pendingMove = 0L
                }
                lastEnd = end
            }
        }
        closeStretch()

        val unmeasured = (windowS - sleepS - stillS - movingS).coerceAtLeast(0L)
        return DayBalance(
            windowS = windowS,
            sleepS = sleepS,
            stillS = stillS,
            movingS = movingS,
            unmeasuredS = unmeasured,
            longestStillS = longest,
            longStillStretches = longCount,
        )
    }
}
