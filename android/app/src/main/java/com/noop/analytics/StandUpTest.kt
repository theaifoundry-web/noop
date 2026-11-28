package com.noop.analytics

import kotlin.math.roundToInt

/**
 * Fork: maths for the morning stand-up (active stand / orthostatic) test.
 *
 * Protocol (active stand test as used in autonomic clinics; Freeman et al. 2011 consensus statement on
 * orthostatic hypotension and POTS, Sheldon et al. 2015 HRS consensus): lie still for a few minutes, then
 * stand up and stand still. Heart rate normally jumps for 10–20 seconds after standing, then settles 10–20
 * bpm above lying. A SUSTAINED rise of 30 bpm or more within 10 minutes (40 for ages 12–19), without a
 * blood-pressure fall, is the threshold doctors use when they look at POTS. A blood-pressure fall of 20
 * systolic or 10 diastolic within 3 minutes is the usual definition of orthostatic hypotension.
 *
 * This only measures and explains; it never diagnoses.
 */
object StandUpTest {

    /** Heart-rate samples as (secondsSinceStart, bpm). */
    data class Result(
        val lyingHr: Double,
        val peakRise: Double,
        val sustainedRise: Double,
        val hrAt1: Double?,
        val hrAt3: Double?,
        val hrAt5: Double?,
        val hrAt10: Double?,
        val standSeconds: Int,
    )

    private fun median(xs: List<Double>): Double? {
        if (xs.isEmpty()) return null
        val s = xs.sorted(); val n = s.size
        return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2.0
    }

    /**
     * [lying] and [standing] are samples with time measured from the start of each phase.
     * Lying baseline = median of the last 60 s lying. Peak = highest 5-s median in the first 60 s standing.
     * Sustained = median of everything from 60 s standing to the end (needs ≥ 90 s standing).
     */
    fun analyse(lying: List<Pair<Int, Int>>, standing: List<Pair<Int, Int>>): Result? {
        if (lying.isEmpty() || standing.isEmpty()) return null
        val lyingEnd = lying.maxOf { it.first }
        val base = median(lying.filter { it.first >= lyingEnd - 60 }.map { it.second.toDouble() }) ?: return null
        val standEnd = standing.maxOf { it.first }
        if (standEnd < 90) return null
        val early = standing.filter { it.first <= 60 }.sortedBy { it.first }
        var peak = early.maxOfOrNull { it.second.toDouble() } ?: base
        // Smooth single-sample spikes: highest median over any 5-second window.
        if (early.size >= 5) {
            peak = (0..(early.size - 5)).maxOf { i -> median(early.subList(i, i + 5).map { it.second.toDouble() })!! }
        }
        val sustained = median(standing.filter { it.first >= 60 }.map { it.second.toDouble() }) ?: return null
        fun at(sec: Int): Double? = median(standing.filter { it.first in (sec - 10)..(sec + 10) }.map { it.second.toDouble() })
        return Result(
            lyingHr = base,
            peakRise = peak - base,
            sustainedRise = sustained - base,
            hrAt1 = at(60), hrAt3 = at(180).takeIf { standEnd >= 170 }, hrAt5 = at(300).takeIf { standEnd >= 290 },
            hrAt10 = at(600).takeIf { standEnd >= 590 },
            standSeconds = standEnd,
        )
    }

    enum class HrBand { USUAL, HIGH_NORMAL, ABOVE_THRESHOLD }

    fun hrBand(sustainedRise: Double, age: Int): HrBand {
        val threshold = if (age in 12..19) 40.0 else 30.0
        return when {
            sustainedRise >= threshold -> HrBand.ABOVE_THRESHOLD
            sustainedRise >= threshold - 10 -> HrBand.HIGH_NORMAL
            else -> HrBand.USUAL
        }
    }

    /** True when a blood-pressure fall meets the usual orthostatic-hypotension definition (≥20 / ≥10 mmHg). */
    fun bpDropMeetsDefinition(sysDrop: Double?, diaDrop: Double?): Boolean =
        (sysDrop != null && sysDrop >= 20) || (diaDrop != null && diaDrop >= 10)

    fun summary(r: Result, age: Int, sysDrop: Double?, diaDrop: Double?): String {
        val rise = r.sustainedRise.roundToInt()
        val band = when (hrBand(r.sustainedRise, age)) {
            HrBand.USUAL -> "That's within the usual range (under 20 bpm)."
            HrBand.HIGH_NORMAL -> "That's on the higher side of normal (20 to 29 bpm). Fluids and salt earlier in the morning often help, if your doctor agrees."
            HrBand.ABOVE_THRESHOLD -> "That's at or above the 30 bpm threshold doctors use when they look at POTS. One reading isn't a diagnosis: repeat it on a few mornings and show the trend to your doctor."
        }
        val bp = when {
            sysDrop == null && diaDrop == null -> ""
            bpDropMeetsDefinition(sysDrop, diaDrop) -> " Your blood pressure fell ${sysDrop?.roundToInt() ?: 0}/${diaDrop?.roundToInt() ?: 0} mmHg on standing, which meets the usual definition of orthostatic hypotension. Share this with your doctor."
            else -> " Your blood pressure fell ${sysDrop?.roundToInt() ?: 0}/${diaDrop?.roundToInt() ?: 0} mmHg, under the 20/10 mmHg mark."
        }
        return "Your heart rate rose $rise bpm and stayed up after standing (peak +${r.peakRise.roundToInt()} in the first minute). $band$bp"
    }
}
