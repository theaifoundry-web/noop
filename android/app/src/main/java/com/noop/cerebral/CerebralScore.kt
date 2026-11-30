package com.noop.cerebral

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Fork: the Cerebral tab's daily routine, symptoms and score (Android only, not part of the `.noopbak`
 * whitelist, no Swift twin). Pure: everything the score needs is passed in, so the tab, the Today headline
 * and the coach all compute it through this one object and can never show different numbers.
 *
 * Day score (0 to 100) = 60% effort + 25% symptoms + 15% band markers. When there are no band markers
 * for a day the other two are re-weighted to keep their 60:25 ratio.
 *
 * The Cerebral score is a rolling 7-day average of day scores, weighted toward recent days (each day back
 * counts [DECAY] times the one after it, so today is about a quarter). Days before the user started using
 * the tab are left out rather than counted as zero.
 */
object CerebralScore {

    const val EFFORT_WEIGHT = 0.60
    const val SYMPTOM_WEIGHT = 0.25
    const val MARKER_WEIGHT = 0.15

    /** Each day back counts this much of the day after it. 0.8 over 7 days puts about 25% on today. */
    const val DECAY = 0.8
    const val WINDOW_DAYS = 7

    /** Points one symptom takes off the 0–100 symptom part, per severity step (1–5). */
    const val SYMPTOM_POINTS_PER_SEVERITY = 6.0

    /** Zone 2 minutes that tick the daily Zone 2 item. */
    const val ZONE2_GOAL_MIN = 30.0

    /** Sleep hours that give full credit. */
    const val SLEEP_GOAL_H = 7.5

    // ---------------------------------------------------------------- workouts

    /** One workout as Cerebral sees it: length, minutes in each heart-rate zone (Z1..Z5) and whether it is strength work. */
    data class WorkoutInput(
        val label: String,
        val durationMin: Double,
        val zoneMinutes: List<Double>?,
        val strength: Boolean,
    ) {
        fun zone(n: Int): Double = zoneMinutes?.getOrNull(n - 1) ?: 0.0
    }

    /** How one workout moved the effort part, in effort points (the effort part is 0–100). */
    data class WorkoutImpact(val label: String, val points: Double, val reason: String)

    /** Minutes in Zone 2–3 count up to this many effort points. */
    const val Z23_MAX_POINTS = 10.0
    const val Z23_POINTS_PER_MIN = 0.3
    /** A strength session of at least [STRENGTH_MIN_MIN] minutes adds this. */
    const val STRENGTH_POINTS = 4.0
    const val STRENGTH_MIN_MIN = 20.0
    /** Zone 4–5 minutes past this many start to count against the day. */
    const val Z45_FREE_MIN = 10.0
    const val Z45_POINTS_PER_MIN = 0.4
    const val Z45_MAX_PENALTY = 10.0
    /** Sessions shorter than this are neutral. */
    const val SHORT_MIN = 10.0

    fun workoutImpact(w: WorkoutInput): WorkoutImpact {
        if (w.durationMin < SHORT_MIN) return WorkoutImpact(w.label, 0.0, "under ${SHORT_MIN.toInt()} min, neutral")
        var pts = 0.0
        val parts = ArrayList<String>()
        val z23 = w.zone(2) + w.zone(3)
        if (z23 > 0) {
            val p = min(Z23_MAX_POINTS, z23 * Z23_POINTS_PER_MIN)
            pts += p
            parts += "${z23.roundToInt()} min in Zone 2–3"
        }
        if (w.strength && w.durationMin >= STRENGTH_MIN_MIN) {
            pts += STRENGTH_POINTS
            parts += "strength session"
        }
        val z45 = w.zone(4) + w.zone(5)
        if (z45 > Z45_FREE_MIN) {
            val p = min(Z45_MAX_PENALTY, (z45 - Z45_FREE_MIN) * Z45_POINTS_PER_MIN)
            pts -= p
            parts += "${z45.roundToInt()} min in Zone 4–5"
        }
        if (parts.isEmpty()) parts += "no zone time recorded"
        return WorkoutImpact(w.label, pts, parts.joinToString(", "))
    }

    // ---------------------------------------------------------------- markers

    /** Band readings for one day. Each is optional. */
    data class Markers(
        /** Sustained heart-rate rise on standing (bpm), from the latest stand-up check within 3 days. */
        val standUpRise: Double? = null,
        /** That day's HRV divided by the 30-day median (1.0 = usual). */
        val hrvRatio: Double? = null,
        /** That day's resting HR minus the 30-day median (bpm). */
        val rhrDelta: Double? = null,
    ) {
        val isEmpty: Boolean get() = standUpRise == null && hrvRatio == null && rhrDelta == null
    }

    private fun lerp(x: Double, x0: Double, y0: Double, x1: Double, y1: Double): Double {
        if (x <= x0) return y0
        if (x >= x1) return y1
        return y0 + (y1 - y0) * (x - x0) / (x1 - x0)
    }

    fun standUpPart(rise: Double): Double = lerp(rise, 15.0, 100.0, 35.0, 20.0)
    fun hrvPart(ratio: Double): Double = lerp(ratio, 0.75, 30.0, 1.0, 100.0)
    fun rhrPart(delta: Double): Double = lerp(delta, 0.0, 100.0, 8.0, 30.0)

    /** The marker part (0–100), or null when the day has none. */
    fun markerPart(m: Markers): Double? {
        val parts = listOfNotNull(m.standUpRise?.let(::standUpPart), m.hrvRatio?.let(::hrvPart), m.rhrDelta?.let(::rhrPart))
        return if (parts.isEmpty()) null else parts.average()
    }

    // ---------------------------------------------------------------- day

    /** One checklist item's state on a day. [credit] is 0..1 (water, desk resets and sleep give partial credit). */
    data class HabitState(val habit: CerebralHabit, val credit: Double, val detail: String? = null) {
        val done: Boolean get() = credit >= 0.999
    }

    data class DayInput(
        val day: String,
        val habits: List<HabitState>,
        val workouts: List<WorkoutInput>,
        val symptomSeverities: List<Int>,
        val markers: Markers,
    )

    /** One line of "What moved your score": a signed number of day-score points and why. */
    data class Contribution(val label: String, val points: Double, val detail: String)

    data class DayResult(
        val day: String,
        val score: Double,
        val effort: Double,
        val symptoms: Double,
        val markers: Double?,
        val workoutImpacts: List<WorkoutImpact>,
        val contributions: List<Contribution>,
    )

    fun symptomPart(severities: List<Int>): Double =
        max(0.0, 100.0 - severities.sumOf { it.coerceIn(1, 5) } * SYMPTOM_POINTS_PER_SEVERITY)

    fun day(input: DayInput): DayResult {
        val totalW = input.habits.sumOf { it.habit.weight }.toDouble()
        val habitShare = if (totalW > 0) input.habits.sumOf { it.habit.weight * it.credit.coerceIn(0.0, 1.0) } / totalW else 0.0
        val impacts = input.workouts.map(::workoutImpact)
        val workoutPts = impacts.sumOf { it.points }
        val effort = (habitShare * 100.0 + workoutPts).coerceIn(0.0, 100.0)
        val symptoms = symptomPart(input.symptomSeverities)
        val markers = markerPart(input.markers)
        val (we, ws, wm) = if (markers == null) {
            val s = EFFORT_WEIGHT + SYMPTOM_WEIGHT
            Triple(EFFORT_WEIGHT / s, SYMPTOM_WEIGHT / s, 0.0)
        } else Triple(EFFORT_WEIGHT, SYMPTOM_WEIGHT, MARKER_WEIGHT)
        val score = (we * effort + ws * symptoms + wm * (markers ?: 0.0)).coerceIn(0.0, 100.0)

        val contribs = ArrayList<Contribution>()
        if (totalW > 0) for (h in input.habits) {
            val full = we * 100.0 * h.habit.weight / totalW
            val c = h.credit.coerceIn(0.0, 1.0)
            if (c > 0) contribs += Contribution(h.habit.label, full * c, h.detail ?: if (h.done) "done" else "partly done")
            if (c < 1) contribs += Contribution(h.habit.label, -full * (1 - c), h.detail ?: if (c > 0) "not finished" else "not done")
        }
        for (w in impacts) if (w.points != 0.0) contribs += Contribution(w.label, we * w.points, w.reason)
        if (input.symptomSeverities.isNotEmpty()) {
            contribs += Contribution(
                if (input.symptomSeverities.size == 1) "1 symptom logged" else "${input.symptomSeverities.size} symptoms logged",
                -ws * (100.0 - symptoms),
                "severity total ${input.symptomSeverities.sum()}",
            )
        }
        if (markers != null) {
            val m = input.markers
            m.standUpRise?.let { contribs += Contribution("Stand-up heart-rate rise", wm * (standUpPart(it) - 70.0) / markerCount(m), "+${it.roundToInt()} bpm") }
            m.hrvRatio?.let { contribs += Contribution("HRV vs your usual", wm * (hrvPart(it) - 70.0) / markerCount(m), "${((it - 1) * 100).roundToInt().let { p -> if (p >= 0) "+$p" else "$p" }}%") }
            m.rhrDelta?.let { contribs += Contribution("Resting heart rate vs usual", wm * (rhrPart(it) - 70.0) / markerCount(m), "${it.roundToInt().let { d -> if (d >= 0) "+$d" else "$d" }} bpm") }
        }
        return DayResult(input.day, score, effort, symptoms, markers, impacts,
            contribs.filter { kotlin.math.abs(it.points) >= 0.05 }.sortedByDescending { kotlin.math.abs(it.points) })
    }

    private fun markerCount(m: Markers): Int = listOfNotNull(m.standUpRise, m.hrvRatio, m.rhrDelta).size.coerceAtLeast(1)

    // ---------------------------------------------------------------- rolling

    /** The weight of each day in the window, newest first, before renormalising for missing days. */
    fun weights(): List<Double> = (0 until WINDOW_DAYS).map { Math.pow(DECAY, it.toDouble()) }

    /**
     * The rolling Cerebral score from day scores ordered NEWEST FIRST (index 0 = today). A null entry is a
     * day before the user started; it is left out and the rest are renormalised. Null when no day counts.
     */
    fun rolling(newestFirst: List<Double?>): Double? {
        val w = weights()
        var sum = 0.0; var wsum = 0.0
        for (i in 0 until min(WINDOW_DAYS, newestFirst.size)) {
            val v = newestFirst[i] ?: continue
            sum += v * w[i]; wsum += w[i]
        }
        return if (wsum > 0) sum / wsum else null
    }

    /** Today's share of the rolling score when all 7 days count (about 0.25). */
    fun todayShare(): Double = weights().let { it[0] / it.sum() }
}
