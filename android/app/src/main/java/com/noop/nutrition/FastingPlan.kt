package com.noop.nutrition

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Fasting window + meal plan — pure logic, no Android types.
 *
 * The day is split into a FAST (overnight, the target length the user picks) and an EATING WINDOW
 * (the rest). The eating window holds three meals and one snack, each a time WINDOW rather than an exact
 * time, spaced so no awake gap is long. That spacing is deliberate: for people whose blood pressure drops
 * after eating or on standing, smaller meals more often are gentler than a few big ones, and a long fast
 * makes dehydration and dizziness more likely, so the default fast is a modest 12 hours.
 *
 * The record of what actually happened comes from logged food: a fast is the gap from the last thing eaten
 * to the first thing eaten the next day. Water, black coffee and anything under [BREAKS_FAST_KCAL] kcal
 * does not break a fast.
 */
object FastingPlan {

    const val DEFAULT_FAST_HOURS = 12
    const val MIN_FAST_HOURS = 10
    const val MAX_FAST_HOURS = 20
    /** Above this the app shows a "check with your doctor" note (low blood pressure, dizziness). */
    const val CAUTION_FAST_HOURS = 14
    const val BREAKS_FAST_KCAL = 15.0
    /** A logged bite this far before a window opens, or after it closes, still counts for it. */
    const val MATCH_EARLY_MIN = 30
    const val MATCH_LATE_MIN = 45

    data class Slot(
        val id: String,
        val label: String,
        /** Minutes after local midnight. May pass 1440 for an eating window that runs past midnight. */
        val startMin: Int,
        val endMin: Int,
        val snack: Boolean = false,
    ) {
        val midMin: Int get() = (startMin + endMin) / 2
    }

    data class TargetChange(val fromDay: String, val hours: Int)

    fun clampHours(h: Int): Int = h.coerceIn(MIN_FAST_HOURS, MAX_FAST_HOURS)

    /** Eating window length for a fast of [fastHours]: 24 h minus the fast. */
    fun eatingWindowMinutes(fastHours: Int): Int = (24 - clampHours(fastHours)) * 60

    /**
     * Three meals + one snack spread across the eating window that starts at [eatStartMin].
     * Breakfast opens the window, dinner closes it, lunch sits ~40% of the way in and the snack ~70%,
     * which keeps every gap between eating times to roughly a third of the window.
     */
    fun defaultSlots(eatStartMin: Int, fastHours: Int): List<Slot> {
        val e = eatingWindowMinutes(fastHours)
        val meal = if (e >= 8 * 60) 60 else 45
        val snack = 30
        val start = eatStartMin.coerceIn(4 * 60, 12 * 60)
        fun at(fraction: Double) = start + (e * fraction).roundToInt()
        val lunchStart = at(0.40) - meal / 2
        val snackStart = at(0.70) - snack / 2
        return listOf(
            Slot("breakfast", "Breakfast", start, start + meal),
            Slot("lunch", "Lunch", lunchStart, lunchStart + meal),
            Slot("snack", "Snack", snackStart, snackStart + snack, snack = true),
            Slot("dinner", "Dinner", start + e - meal, start + e),
        )
    }

    /** Slots tidied: each at least 15 minutes, sorted, no overlaps. */
    fun sanitize(slots: List<Slot>): List<Slot> {
        val sorted = slots.map { if (it.endMin - it.startMin < 15) it.copy(endMin = it.startMin + 15) else it }
            .sortedBy { it.startMin }
        val out = ArrayList<Slot>()
        for (s in sorted) {
            val prevEnd = out.lastOrNull()?.endMin ?: Int.MIN_VALUE
            out += if (s.startMin < prevEnd) {
                val len = s.endMin - s.startMin
                s.copy(startMin = prevEnd, endMin = prevEnd + len)
            } else s
        }
        return out
    }

    /** The fasting target in force on [day] (ISO yyyy-MM-dd): the latest change on or before it. */
    fun targetFor(day: String, history: List<TargetChange>): Int =
        history.filter { it.fromDay <= day }.maxByOrNull { it.fromDay }?.hours?.let(::clampHours)
            ?: history.minByOrNull { it.fromDay }?.hours?.let(::clampHours)
            ?: DEFAULT_FAST_HOURS

    /** Record a new target from [day], replacing a change made earlier the same day. */
    fun withChange(history: List<TargetChange>, day: String, hours: Int): List<TargetChange> {
        val h = clampHours(hours)
        val kept = history.filter { it.fromDay != day }
        val prev = targetForOrNull(day, kept)
        return if (prev == h) kept else (kept + TargetChange(day, h)).sortedBy { it.fromDay }
    }

    private fun targetForOrNull(day: String, history: List<TargetChange>): Int? =
        history.filter { it.fromDay <= day }.maxByOrNull { it.fromDay }?.hours

    data class DayFast(val day: String, val hours: Double, val targetHours: Int, val endedAt: Long) {
        val met: Boolean get() = hours + 0.1 >= targetHours
    }

    /**
     * One fast per day: the gap ending at that day's FIRST meal, measured from the meal before it.
     * [mealTimes] are epoch seconds of food that breaks a fast. Days with no first meal (nothing logged),
     * or whose previous meal is more than 40 h earlier (logging gap, not a real fast), are left out.
     */
    fun dailyFasts(mealTimes: List<Long>, zone: ZoneId, history: List<TargetChange>, fromDay: LocalDate, toDay: LocalDate): List<DayFast> {
        val sorted = mealTimes.sorted()
        val out = ArrayList<DayFast>()
        var d = fromDay
        while (!d.isAfter(toDay)) {
            val dayStart = d.atStartOfDay(zone).toEpochSecond()
            val dayEnd = d.plusDays(1).atStartOfDay(zone).toEpochSecond()
            val idx = sorted.indexOfFirst { it in dayStart until dayEnd }
            if (idx > 0) {
                val gapH = (sorted[idx] - sorted[idx - 1]) / 3600.0
                if (gapH in 0.0..40.0) out += DayFast(d.toString(), gapH, targetFor(d.toString(), history), sorted[idx])
            }
            d = d.plusDays(1)
        }
        return out
    }

    enum class SlotState { EATEN, NOW, UPCOMING, MISSED }

    data class SlotStatus(
        val slot: Slot,
        val state: SlotState,
        val eatenAt: Long?,
        val startEpoch: Long,
        val endEpoch: Long,
        /** Fork: eaten, but outside the slot's window (plus slack). The plan is a guide, not a rule. */
        val offWindow: Boolean = false,
    )

    /** Fork: one logged food that breaks a fast. [snack] when it was logged as a snack. */
    data class Eaten(val ts: Long, val snack: Boolean = false)

    /** Fork: today's slots, plus the times of eating occasions that had no slot left. */
    data class DayMatch(val statuses: List<SlotStatus>, val extras: List<Long>)

    /** Food logged within this many minutes of the previous bite is the same eating occasion. */
    const val OCCASION_GAP_MIN = 30

    /**
     * Fork: group logged food into eating occasions (bites within [OCCASION_GAP_MIN] of each other).
     * An occasion is a snack only when everything in it was logged as a snack; its time is its first bite.
     */
    fun occasions(eaten: List<Eaten>): List<Eaten> {
        val out = ArrayList<Eaten>()
        var startTs = 0L
        var lastTs = 0L
        var allSnack = true
        var open = false
        for (e in eaten.sortedBy { it.ts }) {
            if (open && e.ts - lastTs <= OCCASION_GAP_MIN * 60L) {
                lastTs = e.ts
                allSnack = allSnack && e.snack
                continue
            }
            if (open) out += Eaten(startTs, allSnack)
            startTs = e.ts; lastTs = e.ts; allSnack = e.snack; open = true
        }
        if (open) out += Eaten(startTs, allSnack)
        return out
    }

    /**
     * Fork: today's slots against what was actually eaten, by ORDER rather than by clock. The first meal of
     * the day is breakfast whatever time it was; each later meal takes the nearest main slot still after the
     * last one filled; an occasion logged as a snack fills the snack slot. Matching by window (the old way) labelled a late breakfast "Lunch" and
     * left anything eaten between windows out of the plan entirely. Occasions with no slot left are
     * returned as [DayMatch.extras] so nothing eaten disappears.
     */
    fun matchDay(slots: List<Slot>, day: LocalDate, zone: ZoneId, eaten: List<Eaten>, nowSec: Long): DayMatch {
        val midnight = day.atStartOfDay(zone).toEpochSecond()
        val assigned = arrayOfNulls<Long>(slots.size)
        val extras = ArrayList<Long>()
        var lastMain = -1
        for (occ in occasions(eaten)) {
            val minute = ((occ.ts - midnight) / 60L).toInt()
            fun nearest(c: List<Int>) = c.minByOrNull { kotlin.math.abs(slots[it].midMin - minute) }
            val idx = when {
                occ.snack -> nearest(slots.indices.filter { slots[it].snack && assigned[it] == null })
                // The meal that breaks the fast is breakfast, whatever the clock says.
                lastMain < 0 -> slots.indices.firstOrNull { !slots[it].snack && assigned[it] == null }
                // After that, the nearest main meal still to come, so a skipped lunch leaves dinner as dinner.
                else -> nearest(slots.indices.filter { it > lastMain && !slots[it].snack && assigned[it] == null })
            }
            if (idx == null) { extras += occ.ts; continue }
            assigned[idx] = occ.ts
            if (!occ.snack) lastMain = idx
        }
        val statuses = slots.mapIndexed { i, s ->
            val start = midnight + s.startMin * 60L
            val end = midnight + s.endMin * 60L
            val hit = assigned[i]
            val state = when {
                hit != null -> SlotState.EATEN
                nowSec in start..end -> SlotState.NOW
                nowSec < start -> SlotState.UPCOMING
                else -> SlotState.MISSED
            }
            val off = hit != null && (hit < start - MATCH_EARLY_MIN * 60L || hit > end + MATCH_LATE_MIN * 60L)
            SlotStatus(s, state, hit, start, end, off)
        }
        return DayMatch(statuses, extras)
    }

    /** Today's slots against what was eaten, with every bite treated as a meal. See [matchDay]. */
    fun slotStatuses(slots: List<Slot>, day: LocalDate, zone: ZoneId, mealTimes: List<Long>, nowSec: Long): List<SlotStatus> =
        matchDay(slots, day, zone, mealTimes.map { Eaten(it) }, nowSec).statuses

    enum class Phase { FASTING, EATING_WINDOW, NO_DATA }

    data class Status(
        val phase: Phase,
        val lastMealAt: Long?,
        /** Seconds since the last meal (0 if none logged). */
        val sinceLastMealSec: Long,
        val targetHours: Int,
        /** When the current fast reaches its target (null if no meal logged yet). */
        val targetReachedAt: Long?,
        val windowOpensAt: Long,
        val windowClosesAt: Long,
        val progress: Double,
    )

    /**
     * Where the user is right now. FASTING from the end of today's eating window (or the last meal, if
     * later) until the window opens; EATING_WINDOW inside it. [slots] give the window bounds.
     */
    fun status(nowSec: Long, lastMealAt: Long?, targetHours: Int, slots: List<Slot>, today: LocalDate, zone: ZoneId): Status {
        val midnight = today.atStartOfDay(zone).toEpochSecond()
        val opens = midnight + (slots.minOfOrNull { it.startMin } ?: 8 * 60) * 60L
        val closes = midnight + (slots.maxOfOrNull { it.endMin } ?: 20 * 60) * 60L
        val since = lastMealAt?.let { max(0L, nowSec - it) } ?: 0L
        val reached = lastMealAt?.let { it + targetHours * 3600L }
        val phase = when {
            lastMealAt == null -> Phase.NO_DATA
            nowSec in opens..closes -> Phase.EATING_WINDOW
            else -> Phase.FASTING
        }
        val progress = if (targetHours > 0) min(1.0, since / (targetHours * 3600.0)) else 0.0
        return Status(phase, lastMealAt, since, targetHours, reached, opens, closes, progress)
    }

    /** Longest awake gap between consecutive planned eating times, in minutes (for the plan summary). */
    fun longestGapMinutes(slots: List<Slot>): Int =
        slots.sortedBy { it.startMin }.zipWithNext { a, b -> b.startMin - a.endMin }.maxOrNull() ?: 0

    fun localMinuteOf(epochSec: Long, zone: ZoneId): Int {
        val t = Instant.ofEpochSecond(epochSec).atZone(zone).toLocalTime()
        return t.hour * 60 + t.minute
    }
}
