package com.noop.nutrition

import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Caffeine Window — pure planner. No Android types; everything is epoch seconds so a window that crosses
 * midnight (late bedtime, night shift) just works.
 *
 * How the window is built:
 *  1. WAKE-UP BUFFER: for the first [Inputs.bufferMinutes] after waking (default 90) the body is still
 *     clearing sleep pressure on its own, so caffeine is better held back. Yellow.
 *  2. OPEN WINDOW: from the end of the buffer until the CUT-OFF. Green.
 *  3. CUT-OFF: the latest moment a standard drink ([Inputs.standardDoseMg], default 107 mg ≈ a 250 ml brewed
 *     coffee) could be taken and still leave the total caffeine in the body at bedtime under the
 *     sleep-safe level ([Inputs.sleepSafeMg], default 30 mg). It is DYNAMIC: caffeine already on board
 *     uses up part of that budget, so every logged drink pulls the cut-off earlier. If what is already
 *     on board will still be above the sleep-safe level at bedtime, there is no cut-off left: red.
 *  4. SLEEP ADJUSTMENT: last night's sleep nudges the cut-off — a short or poor night pulls it earlier
 *     (more sensitive to caffeine, and the next night matters more); a long, efficient, well-recovered
 *     night earns a small bonus.
 *
 * Caffeine is modelled as first-order elimination with the adult-average 5 h half-life (chosen for the
 * user: most people don't know their own clearance speed).
 * It is an estimate from what was logged, not a measurement.
 */
object CaffeineWindow {

    /** User-selectable clearance speeds (hours). Typical healthy adults average ~5 h; the spread is wide. */
    enum class Metabolism(val label: String, val halfLifeHours: Double, val blurb: String) {
        FAST("Fast", 4.0, "Caffeine wears off quickly for you"),
        TYPICAL("Typical", 5.0, "The adult average"),
        SLOW("Slow", 7.0, "Caffeine lingers (e.g. sensitive to it, pregnancy, some medications)");

        companion object {
            fun fromName(n: String?): Metabolism = entries.firstOrNull { it.name == n } ?: TYPICAL
        }
    }

    enum class SleepAdjustment(val label: String, val minutes: Int, val explain: String) {
        NONE("Normal", 0, "Last night looked normal, so your usual cut-off applies."),
        BONUS("Bonus", 15, "You slept long and well, so you get up to 15 minutes more today, but never past the research limit before bed."),
        EARLY("Early cut-off", -60, "Last night was short or restless, so your cut-off is an hour earlier to protect tonight."),
        GO_EASY("Go easy", -90, "Last night was very short. Keep caffeine light today and stop early to catch up on sleep tonight."),
        UNKNOWN("No sleep data", 0, "No sleep found for last night, so your usual cut-off applies."),
    }

    enum class Phase { BEFORE_WAKE, BUFFER, OPEN, CLOSED, AFTER_BEDTIME }

    data class Intake(val atEpochSec: Long, val mg: Double?)

    data class Inputs(
        val nowEpochSec: Long,
        val wakeEpochSec: Long,
        val bedEpochSec: Long,
        val intakes: List<Intake>,
        val metabolism: Metabolism = Metabolism.TYPICAL,
        val adjustment: SleepAdjustment = SleepAdjustment.NONE,
        val bufferMinutes: Int = 90,
        val standardDoseMg: Double = STANDARD_CUP_MG,
        val sleepSafeMg: Double = SLEEP_SAFE_MG,
        /** Latest cup no later than this many hours after waking, however late bedtime is. */
        val maxHoursAfterWake: Double = MAX_HOURS_AFTER_WAKE,
    )

    /** Gardiner et al. 2023 (Sleep Med Rev meta-analysis): a 250 ml coffee ≈ 107 mg. */
    const val STANDARD_CUP_MG = 107.0
    /** Same review: that cup needs ≥ 8.8 h before bed to avoid losing sleep time. */
    const val MIN_HOURS_BEFORE_BED = 8.8
    /** What a 107 mg cup leaves after ~9 h at a 5 h half-life (~31 mg); also what a 217 mg
     *  pre-workout leaves after the review's 13.2 h (~35 mg). Rounded down to stay on the safe side. */
    const val SLEEP_SAFE_MG = 30.0
    /** Daytime cap anchored on waking: caffeine is a morning-to-early-afternoon tool. */
    const val MAX_HOURS_AFTER_WAKE = 8.0

    data class Plan(
        val wakeEpochSec: Long,
        val bedEpochSec: Long,
        /** End of the wake-up buffer — the window opens here. */
        val windowStartEpochSec: Long,
        /** Latest time for a standard drink; null = no room left today (already too much on board). */
        val cutoffEpochSec: Long?,
        /** The cut-off you would have with NOTHING logged today, for comparison ("your coffee moved it"). */
        val baseCutoffEpochSec: Long?,
        val phase: Phase,
        val mgNow: Double,
        val mgAtBedtime: Double,
        /** When the body level drops below the sleep-safe level (null if it already is). */
        val safeAgainEpochSec: Long?,
        /** True when the green window has no room at all (opens after it closes). */
        val windowEmpty: Boolean,
        /** Intakes without an amount that were counted as a standard drink. */
        val assumedDoseCount: Int,
        val adjustment: SleepAdjustment,
        val sleepSafeMg: Double,
        val halfLifeHours: Double,
    )

    /** mg left from one dose of [doseMg], [hours] after intake. Future (negative) time → nothing yet. */
    fun remaining(doseMg: Double, hours: Double, halfLifeHours: Double): Double {
        if (hours < 0 || doseMg <= 0 || halfLifeHours <= 0) return 0.0
        return doseMg * 0.5.pow(hours / halfLifeHours)
    }

    /** Body level (mg) at [atEpochSec] from every intake taken at or before that moment. */
    fun levelAt(intakes: List<Intake>, atEpochSec: Long, halfLifeHours: Double, standardDoseMg: Double): Double =
        intakes.sumOf { i ->
            val dose = i.mg ?: standardDoseMg
            remaining(dose, (atEpochSec - i.atEpochSec) / 3600.0, halfLifeHours)
        }

    /**
     * Latest moment a [doseMg] drink can be taken so the level at [bedEpochSec] stays ≤ [safeMg], given
     * [existingAtBed] mg already projected for bedtime. Null when [existingAtBed] already uses the budget.
     */
    fun latestDoseTime(bedEpochSec: Long, existingAtBed: Double, doseMg: Double, safeMg: Double, halfLifeHours: Double): Long? {
        val budget = safeMg - existingAtBed
        if (budget <= 0.0) return null
        if (doseMg <= budget) return bedEpochSec - 2 * 3600L // tiny dose: still keep 2 h clear of bed
        val hoursBefore = halfLifeHours * (ln(doseMg / budget) / ln(2.0))
        return bedEpochSec - (hoursBefore * 3600.0).toLong()
    }

    fun plan(input: Inputs): Plan {
        val h = input.metabolism.halfLifeHours
        val wake = input.wakeEpochSec
        // A bedtime that isn't comfortably after waking is repaired to wake + 16 h.
        val bed = if (input.bedEpochSec - wake < 4 * 3600L) wake + 16 * 3600L else input.bedEpochSec
        val windowStart = wake + input.bufferMinutes * 60L

        // Only intakes from this waking day (or the hours just before it) matter; older ones have decayed
        // and are counted anyway by levelAt (they contribute almost nothing).
        val intakes = input.intakes.filter { it.atEpochSec <= input.nowEpochSec + 60 }
        val existingAtBed = levelAt(intakes, bed, h, input.standardDoseMg)

        val adj = input.adjustment.minutes * 60L
        // Three limits, the earliest wins:
        //  - the dose budget (what is already on board must still fall under the sleep-safe level),
        //  - the wake anchor (no later than maxHoursAfterWake after getting up),
        //  - the research floor (never closer than 8.8 h to bed; a good night can't buy past it).
        val wakeCap = wake + (input.maxHoursAfterWake * 3600).toLong()
        val researchCap = bed - (MIN_HOURS_BEFORE_BED * 3600).toLong()
        fun clampCut(t: Long?): Long? = t?.let { min(min(it, wakeCap) + adj, researchCap + min(0L, adj)) }
        val cutoff = clampCut(latestDoseTime(bed, existingAtBed, input.standardDoseMg, input.sleepSafeMg, h))
        val baseCutoff = clampCut(latestDoseTime(bed, 0.0, input.standardDoseMg, input.sleepSafeMg, h))

        val now = input.nowEpochSec
        val phase = when {
            now < wake -> Phase.BEFORE_WAKE
            now >= bed -> Phase.AFTER_BEDTIME
            now < windowStart -> Phase.BUFFER
            cutoff == null || now > cutoff -> Phase.CLOSED
            else -> Phase.OPEN
        }

        val mgNow = levelAt(intakes, now, h, input.standardDoseMg)
        val safeAgain: Long? = if (mgNow <= input.sleepSafeMg) null else {
            // Solve forward in 5-minute steps (handles several overlapping doses exactly enough).
            var t = now
            val limit = now + 48 * 3600L
            while (t < limit && levelAt(intakes, t, h, input.standardDoseMg) > input.sleepSafeMg) t += 300
            t
        }

        return Plan(
            wakeEpochSec = wake,
            bedEpochSec = bed,
            windowStartEpochSec = windowStart,
            cutoffEpochSec = cutoff,
            baseCutoffEpochSec = baseCutoff,
            phase = phase,
            mgNow = mgNow,
            mgAtBedtime = existingAtBed,
            safeAgainEpochSec = safeAgain,
            windowEmpty = cutoff == null || cutoff <= windowStart,
            assumedDoseCount = intakes.count { it.mg == null },
            adjustment = input.adjustment,
            sleepSafeMg = input.sleepSafeMg,
            halfLifeHours = h,
        )
    }

    /**
     * Classify last night's sleep into an adjustment. [sleepHours] = main-sleep duration, [efficiency] in
     * percent (0..100, null if unknown), [recovery] the 0..100 Charge/recovery score (null if unknown).
     */
    fun adjustmentFor(sleepHours: Double?, efficiency: Double?, recovery: Double?): SleepAdjustment {
        if (sleepHours == null || sleepHours <= 0.0) return SleepAdjustment.UNKNOWN
        val eff = efficiency?.let { if (it <= 1.0) it * 100.0 else it }
        return when {
            sleepHours < 5.0 -> SleepAdjustment.GO_EASY
            sleepHours < 6.0 -> SleepAdjustment.EARLY
            recovery != null && recovery < 34.0 -> SleepAdjustment.EARLY
            eff != null && eff < 75.0 -> SleepAdjustment.EARLY
            sleepHours >= 7.5 && (recovery?.let { it >= 67.0 } ?: (eff?.let { it >= 88.0 } ?: false)) ->
                SleepAdjustment.BONUS
            else -> SleepAdjustment.NONE
        }
    }

    /**
     * Typical bedtime as minutes after midnight from recent sleep onsets ([onsetMinutes], 0..1439). Times
     * before noon are treated as "after midnight" (+1440) so 23:30 and 00:30 average to midnight, not noon.
     * Returns a value in 0..2879 (≥1440 = after midnight); null when there is no data.
     */
    fun typicalBedMinute(onsetMinutes: List<Int>): Int? {
        if (onsetMinutes.isEmpty()) return null
        val shifted = onsetMinutes.map { if (it < 12 * 60) it + 1440 else it }.sorted()
        val mid = shifted.size / 2
        return if (shifted.size % 2 == 1) shifted[mid] else (shifted[mid - 1] + shifted[mid]) / 2
    }

    /** A sampled body-level curve for the chart: (epochSec, mg) every [stepMin] minutes. */
    fun curve(intakes: List<Intake>, fromEpochSec: Long, toEpochSec: Long, halfLifeHours: Double, standardDoseMg: Double, stepMin: Int = 10): List<Pair<Long, Double>> {
        if (toEpochSec <= fromEpochSec) return emptyList()
        val out = ArrayList<Pair<Long, Double>>()
        var t = fromEpochSec
        val step = max(1, stepMin) * 60L
        while (t <= toEpochSec) {
            out += t to levelAt(intakes, t, halfLifeHours, standardDoseMg)
            t += step
        }
        return out
    }

    /** Common drinks (mg). Values are typical servings; brands vary. */
    val presets: List<Pair<String, Int>> = listOf(
        "Espresso" to 63,
        "Double espresso" to 126,
        "Coffee mug" to 95,
        "Large coffee" to 180,
        "Black tea" to 47,
        "Green tea" to 28,
        "Cola can" to 34,
        "Energy drink" to 80,
        "Pre-workout" to 200,
    )
}
