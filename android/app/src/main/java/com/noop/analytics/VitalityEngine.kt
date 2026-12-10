package com.noop.analytics

import kotlin.math.abs

// VitalityEngine.kt — 0–100 "Vitality" wellness score + optional "Body Age in years".
// Byte-for-byte mirror of Strand/Packages/StrandAnalytics/Sources/StrandAnalytics/VitalityEngine.swift.
//
// INDEPENDENT implementation of the published method WHOOP's "Healthspan / WHOOP Age" also uses (NOT
// medical advice; a wellness comparison, never a clinical biological age): map each wearable input to its
// published all-cause-mortality hazard ratio vs a population reference, sum the log-hazards with an
// overlap correction (correlated inputs), and convert to a "years of aging" offset via the Gompertz
// mortality-rate doubling time (~8 years per doubling). Body Age = chronological age + Δage; average =
// own age, healthier = younger. Presented with a ±band and a hard "wellness, not a clinical age" rule.
object VitalityEngine {

    private const val lnHazardPerYear = 0.6931471805599453 / 8.0   // ln(2)/8 ≈ 0.0866
    /** Fork (Dec 2026): 0.85, up from 0.75. The heavier shrink was for three overlapping cardiovascular
     *  inputs (resting HR, HRV and cardio fitness all measure much the same thing). With resting HR and HRV
     *  no longer counted, the remaining factors (cardio fitness, body size, sleep, steps, diet) overlap far
     *  less, so less is taken off the sum. */
    const val overlapShrink = 0.85
    /** Fork: reference timing-regularity credit and log-hazard per unit of it, see [contributions]. */
    const val REGULARITY_REFERENCE = 0.5
    const val REGULARITY_LN_PER_UNIT = 0.30
    const val minBodyAge = 20.0
    const val maxBodyAge = 90.0
    private const val vitalityPerYear = 2.5
    const val minFactors = 3
    const val bandYears = 5.0

    data class Inputs(
        val chronoAge: Double,
        val restingHR: Double? = null,
        val vo2max: Double? = null,
        val expectedVO2max: Double? = null,
        val sleepHours: Double? = null,
        val sleepConsistency: Double? = null,
        /** Fork: bed/wake TIMING regularity (0–1, [SleepTiming.timingConsistency]), the same number the Sleep
         *  score's "Regular bed and wake times" uses. When set it replaces [sleepConsistency], so the two
         *  screens can never disagree about how regular your sleep is. */
        val sleepRegularity: Double? = null,
        val rmssd: Double? = null,
        val rmssdNorm: Double? = null,
        val steps: Double? = null,
        /** Body-mass index (kg/m²) from the profile; null drops the factor. */
        val bmi: Double? = null,
        /** True when [restingHR] is the SLEEPING resting HR NOOP banks nightly. The 65 bpm reference is an
         *  awake resting rate, so a sleeping value is lifted by
         *  [FitnessAgeEngine.sleepingToSeatedRhrOffsetBpm] first; without it everyone read younger. */
        val restingHRIsSleeping: Boolean = false,
        /** Fork: smart-scale and blood inputs (see [BodyExtras]). All optional; null drops the factor. */
        val extras: BodyExtras.Values? = null,
        /** Fork: the 7-day Nutrition Index (0–100, [com.noop.nutrition.NutritionIndex]) for the same week.
         *  Null (too few logged days) drops the factor. */
        val dietIndex: Double? = null,
    )

    data class Contribution(val key: String, val label: String, val lnHazard: Double)

    data class Result(
        val vitality: Double,
        val bodyAge: Double,
        val chronoAge: Double,
        val deltaYears: Double,
        val bandYears: Double,
        val contributions: List<Contribution>,
        val factorsUsed: Int,
    )

    /** Nocturnal RMSSD ~50th-pct by age (ms), piecewise-linear between decade anchors (WHOOP-window
     *  norms). The reference for the HRV factor — a person at the age norm contributes 0. */
    fun rmssdNorm(forAge: Double): Double {
        val anchors = listOf(20.0 to 47.0, 30.0 to 40.0, 40.0 to 33.0, 50.0 to 29.0, 60.0 to 25.0, 70.0 to 22.0, 80.0 to 20.0)
        if (forAge <= anchors.first().first) return anchors.first().second
        if (forAge >= anchors.last().first) return anchors.last().second
        for (i in 1 until anchors.size) {
            if (forAge <= anchors[i].first) {
                val (a0, v0) = anchors[i - 1]; val (a1, v1) = anchors[i]
                return v0 + (v1 - v0) * (forAge - a0) / (a1 - a0)
            }
        }
        return anchors.last().second
    }

    /** Sleep regularity (0–1) from nightly sleep durations (hours): 1 − coefficient of variation,
     *  clamped. < 3 nights → null. */
    fun sleepConsistency(nightlyHours: List<Double>): Double? {
        val xs = nightlyHours.filter { it > 0 }
        if (xs.size < 3) return null
        val mean = xs.sum() / xs.size
        if (mean <= 0) return null
        val variance = xs.sumOf { (it - mean) * (it - mean) } / xs.size
        val cv = kotlin.math.sqrt(variance) / mean
        return (1 - cv).coerceIn(0.0, 1.0)
    }

    /** Per-factor signed log-hazard vs the population reference (positive ages you, negative protective).
     *  Conservative published per-unit hazard ratios — see the Swift file for citations. */
    fun contributions(inputs: Inputs): List<Contribution> {
        val out = ArrayList<Contribution>()
        // Fork (Dec 2026): resting heart rate and HRV are no longer Fitness Age factors. Both swing night to
        // night with sleep, stress, alcohol and illness, so they made a "fitness" age move with last week's
        // recovery, and they double-counted cardio fitness, which is already estimated partly from resting
        // HR. They stay in Charge, where day-to-day change is the point. [Inputs.restingHR] and
        // [Inputs.rmssd] are still accepted so callers need not change, and are ignored here.
        val vo2 = inputs.vo2max; val exp = inputs.expectedVO2max
        if (vo2 != null && exp != null && exp > 0) {
            out.add(Contribution("vo2max", "Cardio fitness", ((exp - vo2) / 3.5).coerceIn(-4.0, 4.0) * 0.130))
        }
        inputs.sleepHours?.let {
            val dev = maxOf(0.0, abs(it - 7.5) - 0.5)
            out.add(Contribution("sleep", "Sleep duration", dev.coerceIn(0.0, 3.0) * 0.110))
        }
        val timing = inputs.sleepRegularity
        if (timing != null) {
            // Fork: timing credit 0.5 (bed and wake times moving by about 50 minutes) is the reference. Full
            // credit (within ~15 min) to none (90 min or more) spans ln 0.30 ≈ HR 1.35, between the adjusted
            // regularity–mortality gradient in UK Biobank (Windred 2024) and bedtime SD > 90 min in MESA
            // (Huang & Redline 2019). About ±1.3 years at the ends.
            out.add(Contribution("consistency", "Sleep regularity", (REGULARITY_REFERENCE - timing.coerceIn(0.0, 1.0)) * REGULARITY_LN_PER_UNIT))
        } else inputs.sleepConsistency?.let {
            out.add(Contribution("consistency", "Sleep regularity", (0.75 - it.coerceIn(0.0, 1.0)) * 0.450))
        }
        inputs.steps?.let {
            val deficit = (7000 - it.coerceIn(0.0, 11000.0)) / 1000
            out.add(Contribution("steps", "Daily steps", deficit.coerceIn(-4.0, 4.0) * 0.064))
        }
        // Fork: a measured body-fat % replaces BMI (BMI is only a stand-in for body fat), so the two never double-count.
        val ex = inputs.extras
        if (ex != null) out.addAll(BodyExtras.contributions(ex, inputs.chronoAge))
        if (ex?.bodyFatPct == null) inputs.bmi?.takeIf { it > 0 }?.let {
            // Fork (Dec 2026): the published category hazards instead of one straight line, and half
            // weight when a cardio-fitness estimate is also counted. See [bmiLnHazard].
            val fitnessCounted = inputs.vo2max != null && inputs.expectedVO2max != null
            val ln = bmiLnHazard(it) * if (fitnessCounted) BMI_WITH_FITNESS_WEIGHT else 1.0
            out.add(Contribution("bmi", "Body mass index", ln))
        }
        inputs.dietIndex?.let { idx ->
            out.add(Contribution("diet", "Diet quality", dietLnHazard(idx)))
        }
        // Fork: the blood test is no longer part of Fitness Age. The blood age is shown on its own in the Lab Book.
        return out
    }

    /**
     * Fork: BMI log-hazard from the Global BMI Mortality Collaboration (Lancet 2016, never-smokers, all-cause)
     * category hazard ratios, placed at each category's midpoint and joined linearly: 25 kg/m² → 0,
     * 26.25 → HR 1.07, 28.75 → 1.20, 32.5 → 1.45, 37.5 → 1.94, held at the 40 kg/m² value above. One-sided:
     * the low-BMI arm is confounded by illness. The old single line (HR 1.31 per 5 units from 25) overstated
     * the 25–30 band, where most people with a muscular or stocky build sit.
     */
    fun bmiLnHazard(bmi: Double): Double {
        val xs = doubleArrayOf(25.0, 26.25, 28.75, 32.5, 37.5, 40.0)
        val ys = doubleArrayOf(0.0, 0.0677, 0.1823, 0.3716, 0.6627, 0.8082)
        val b = bmi.coerceIn(25.0, 40.0)
        for (i in 1 until xs.size) if (b <= xs[i]) {
            return ys[i - 1] + (ys[i] - ys[i - 1]) * (b - xs[i - 1]) / (xs[i] - xs[i - 1])
        }
        return ys.last()
    }

    /**
     * Fork: BMI counts at this weight when a cardio-fitness estimate is also in the model. Fitness explains
     * much of BMI's risk (fit people with a BMI of 25–35 had mortality close to fit people of normal weight
     * in the Barry 2014 meta-analysis), and the no-waist cardio estimate (Jackson 1990) already lowers
     * VO₂max for a higher BMI, so counting BMI in full as well charged body size twice.
     */
    const val BMI_WITH_FITNESS_WEIGHT = 0.5

    /**
     * Fork: diet-quality log-hazard from the 7-day Nutrition Index. Healthy-eating scores (HEI, AHEI,
     * Mediterranean, DASH) put the best-eating fifth at about HR 0.78 for all-cause mortality against the
     * worst fifth (Schwingshackl 2018 meta-analysis). An index of 50 is the reference (0); 20 or under adds
     * ln(1/0.78)/2, 80 or over takes the same off. About ±1 year at the ends.
     */
    fun dietLnHazard(index: Double): Double = (DIET_REFERENCE - index.coerceIn(20.0, 80.0)) / 60.0 * DIET_LN_SPAN

    const val DIET_REFERENCE = 50.0
    const val DIET_LN_SPAN = 0.2485 // ln(1 / 0.78)

    /** BMI (kg/m²) from profile weight/height, or null when either is unset. */
    fun bmiOrNull(weightKg: Double, heightCm: Double): Double? =
        if (weightKg > 0 && heightCm > 0) FitnessAgeEngine.bmi(weightKg, heightCm) else null

    /** Full Vitality + Body Age. Returns null until at least [minFactors] inputs are present. */
    fun compute(inputs: Inputs): Result? {
        if (inputs.chronoAge <= 0) return null
        val contribs = contributions(inputs)
        if (contribs.size < minFactors) return null
        val sumLn = contribs.sumOf { it.lnHazard } * overlapShrink
        val deltaAge = sumLn / lnHazardPerYear
        val bodyAge = (inputs.chronoAge + deltaAge).coerceIn(minBodyAge, maxBodyAge)
        val delta = inputs.chronoAge - bodyAge
        val vitality = (50 + delta * vitalityPerYear).coerceIn(0.0, 100.0)
        return Result(vitality, bodyAge, inputs.chronoAge, delta, bandYears, contribs, contribs.size)
    }
}
