package com.noop.analytics

import com.noop.data.LabMarkerRow
import kotlin.math.ln

/**
 * Fork: smart-scale and blood-test inputs to Body Age, read from the Lab Book.
 *
 * Research behind each weight (log hazard ratios for all-cause mortality, added to the wearable factors
 * in [VitalityEngine] and shrunk by its 0.75 overlap factor like every other input):
 *
 * - Body fat %: hazard ratio 1.11 per 10 percentage points (Jayedi et al., Int J Obes 2022, dose-response
 *   meta-analysis). Counted only above a healthy upper level (20% men, 30% women), because very low body
 *   fat in studies mostly reflects illness. When present it replaces BMI, which only stands in for body fat.
 * - Visceral fat: hazard ratio 1.17 per standard deviation of visceral fat (same meta-analysis). Home scales
 *   give a 1–59 index where up to about 10 is normal; we treat 5 index points as roughly one SD.
 * - Lean mass: low fat-free mass index (lean kg / height m²) under 17 men / 15 women (ESPEN malnutrition
 *   criteria) carries about 1.3× mortality in muscle-mass meta-analyses; scaled in over 3 points below.
 * - Blood (PhenoAge, Levine 2018): blood age is blended into Fitness Age at a fixed share instead of being
 *   added as one more risk term. A fresh test with all nine markers counts for [BLOOD_SHARE] (25%) of the
 *   result and the band and scale factors for the other 75%. Blood markers overlap a lot with what the band
 *   already sees (fitness, weight, resting heart rate), so a larger share would count the same thing twice.
 *   A test with only some markers counts for less, in proportion to how much of the panel it had
 *   ([PhenoAge.INFO_WEIGHT]); missing markers count as average. HbA1c stands in for fasting glucose and eGFR
 *   (below 90) for creatinine when those are not on the test. The share fades as the test gets old: full
 *   for 6 months, nothing after 18 months. With no usable blood test the other factors carry 100%.
 *
 * Home bio-impedance scales are noisy (±3–5 points body fat), so scale values use the median of the
 * readings from the last 60 days, and readings older than that are ignored.
 */
object BodyExtras {

    const val SCALE_WINDOW_DAYS = 60
    const val BLOOD_FULL_DAYS = 183
    const val BLOOD_ZERO_DAYS = 548
    /** Share of Fitness Age a fresh, complete blood panel gets. */
    const val BLOOD_SHARE = 0.25
    /** The nine PhenoAge markers must come from draws within this many days of each other. */
    const val PANEL_SPREAD_DAYS = 90

    data class Values(
        val bodyFatPct: Double? = null,
        val visceralFat: Double? = null,
        val leanMassKg: Double? = null,
        val heightCm: Double? = null,
        val female: Boolean = false,
        /** Blood age in years (your age plus [bloodGapYears]) and how much it still counts (0..1, from the test's age). */
        val phenoAge: Double? = null,
        val bloodRecency: Double = 0.0,
        val bloodTakenAt: Long? = null,
        /** PhenoAge markers not on the latest test (they count as average). */
        val phenoMissing: List<String> = PhenoAge.REQUIRED,
        /** Blood age minus your age (negative = younger), from the markers the test had. */
        val bloodGapYears: Double? = null,
        /** Share of the full panel the test had, 0..1 (see [PhenoAge.INFO_WEIGHT]). */
        val bloodCoverage: Double = 0.0,
        /** Markers that went into the blood age, in [PhenoAge.REQUIRED] order. */
        val bloodUsed: List<String> = emptyList(),
        /** Stand-ins used: marker key to the test it came from ("fasting_glucose" to "hba1c"). */
        val bloodSubstitutes: Map<String, String> = emptyMap(),
        /** Markers on the test whose value looked out of range (likely a unit mix-up), so skipped. */
        val bloodOutOfRange: List<String> = emptyList(),
        val lastScaleAt: Long? = null,
    ) {
        /** Share of Fitness Age the blood test carries right now: [BLOOD_SHARE] × coverage × recency. */
        val bloodWeight: Double get() = if (bloodGapYears == null) 0.0 else BLOOD_SHARE * bloodCoverage * bloodRecency

        val ffmi: Double? get() {
            val l = leanMassKg ?: return null; val h = heightCm ?: return null
            if (h <= 0) return null
            val m = h / 100.0
            return l / (m * m)
        }
    }

    fun bodyFatReference(female: Boolean) = if (female) 30.0 else 20.0
    fun ffmiReference(female: Boolean) = if (female) 15.0 else 17.0

    fun contributions(v: Values, chronoAge: Double): List<VitalityEngine.Contribution> = buildList {
        v.bodyFatPct?.let { bf ->
            val over = (bf - bodyFatReference(v.female)).coerceIn(0.0, 25.0)
            add(VitalityEngine.Contribution("body_fat", "Body fat (smart scale)", over / 10.0 * ln(1.11)))
        }
        v.visceralFat?.let { vf ->
            val over = (vf - 10.0).coerceIn(0.0, 20.0)
            add(VitalityEngine.Contribution("visceral_fat", "Visceral fat (smart scale)", over / 5.0 * ln(1.17)))
        }
        v.ffmi?.let { f ->
            val under = (ffmiReference(v.female) - f).coerceIn(0.0, 3.0)
            add(VitalityEngine.Contribution("lean_mass", "Lean mass (smart scale)", under / 3.0 * ln(1.3)))
        }
        // Blood is not a risk term here: VitalityEngine blends it in at [Values.bloodWeight].
    }

    /**
     * Fork: HbA1c (mmol/mol, or % when the value or unit says so) as an equivalent fasting glucose, mmol/L.
     * The line runs through the ADA diagnostic pairs, where HbA1c 5.7% and 6.5% sit at the same risk as
     * fasting glucose 100 and 126 mg/dL. (The ADAG "average glucose" formula is not used: it includes
     * after-meal glucose and would read a normal HbA1c as a high fasting value.)
     */
    fun glucoseFromHba1c(value: Double, unit: String): Double? {
        val pct = if (unit.contains("%") || value < 20.0) value else value / 10.929 + 2.15
        if (pct !in 4.0..15.0) return null
        return ((32.5 * pct - 85.25) / 18.016).takeIf { it >= 2.0 }
    }

    /**
     * Fork: creatinine (µmol/L) back-calculated from eGFR with the CKD-EPI 2021 equation. Only below 90,
     * because labs usually print anything higher as ">90", which carries no number to work back from.
     */
    fun creatinineFromEgfr(egfr: Double, ageYears: Double, female: Boolean): Double? {
        if (egfr !in 5.0..89.9 || ageYears <= 0) return null
        val kappa = if (female) 0.7 else 0.9
        val alpha = if (female) -0.241 else -0.302
        val base = 142.0 * Math.pow(0.9938, ageYears) * (if (female) 1.012 else 1.0)
        val r = egfr / base
        val scrMgDl = if (r <= 1.0) kappa * Math.pow(r, -1.0 / 1.2) else kappa * Math.pow(r, 1.0 / alpha)
        return scrMgDl * 88.42
    }

    /** 1.0 up to 6 months after the test, falling to 0 at 18 months. */
    fun bloodRecency(ageDays: Double): Double = when {
        ageDays <= BLOOD_FULL_DAYS -> 1.0
        ageDays >= BLOOD_ZERO_DAYS -> 0.0
        else -> 1.0 - (ageDays - BLOOD_FULL_DAYS) / (BLOOD_ZERO_DAYS - BLOOD_FULL_DAYS)
    }

    private fun median(xs: List<Double>): Double? {
        if (xs.isEmpty()) return null
        val s = xs.sorted(); val n = s.size
        return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2.0
    }

    /**
     * Build [Values] from Lab Book rows (any category). [nowSec] is the reference time, [heightCm] and
     * [female] come from the profile, [ageYears] is used for PhenoAge.
     */
    fun fromRows(rows: List<LabMarkerRow>, nowSec: Long, heightCm: Double?, female: Boolean, ageYears: Double): Values {
        val scaleFrom = nowSec - SCALE_WINDOW_DAYS * 86_400L
        fun scaleMedian(key: String): Double? =
            median(rows.filter { it.markerKey == key && it.value != null && it.takenAt in scaleFrom..nowSec }.mapNotNull { it.value })
        val scaleKeys = setOf("weight", "body_fat", "visceral_fat", "lean_mass", "muscle_mass", "fat_mass")
        val lastScale = rows.filter { it.markerKey in scaleKeys && it.source.startsWith("ai-scale") }.maxOfOrNull { it.takenAt }
            ?: rows.filter { it.markerKey == "body_fat" || it.markerKey == "visceral_fat" }.maxOfOrNull { it.takenAt }

        // Lean mass: the report's own figure, else weight minus fat mass, else weight × (1 − body fat).
        val lean = scaleMedian("lean_mass") ?: run {
            val w = scaleMedian("weight"); val fm = scaleMedian("fat_mass"); val bf = scaleMedian("body_fat")
            when {
                w != null && fm != null -> w - fm
                w != null && bf != null -> w * (1 - bf / 100.0)
                else -> null
            }
        }

        // Blood: the latest value per marker, from draws within PANEL_SPREAD_DAYS of the newest one, so an
        // old test's leftovers don't mix with this month's. Whatever is there counts (see PhenoAge.partial).
        val bloodKeys = PhenoAge.REQUIRED.toSet() + setOf("lymphocytes_abs", "hba1c", "egfr")
        val latest = HashMap<String, LabMarkerRow>()
        for (r in rows) {
            if (r.value == null || r.markerKey !in bloodKeys || r.takenAt > nowSec + 86_400L) continue
            val cur = latest[r.markerKey]
            if (cur == null || r.takenAt > cur.takenAt) latest[r.markerKey] = r
        }
        val newest = latest.values.maxOfOrNull { it.takenAt }
        if (newest != null) latest.values.removeAll { newest - it.takenAt > PANEL_SPREAD_DAYS * 86_400L }
        val values = HashMap<String, Double>()
        latest.forEach { (k, r) -> if (k != "hba1c" && k != "egfr") values[k] = r.value!! }
        val subs = LinkedHashMap<String, String>()
        if ("fasting_glucose" !in values) latest["hba1c"]?.let { r ->
            glucoseFromHba1c(r.value!!, r.unit)?.let { values["fasting_glucose"] = it; subs["fasting_glucose"] = "hba1c" }
        }
        if ("creatinine" !in values) latest["egfr"]?.let { r ->
            creatinineFromEgfr(r.value!!, ageYears, female)?.let { values["creatinine"] = it; subs["creatinine"] = "egfr" }
        }
        val partial = PhenoAge.partial(values, ageYears)
        val usedRows = latest.filterKeys { k ->
            partial != null && (k in partial.used || (k == "lymphocytes_abs" && "lymphocyte_pct" in partial.used) ||
                subs.entries.any { it.value == k && it.key in partial.used })
        }.values
        val takenAt = usedRows.maxOfOrNull { it.takenAt }
        val recency = usedRows.minOfOrNull { it.takenAt }?.let { bloodRecency((nowSec - it) / 86_400.0) } ?: 0.0
        val present = values.keys + (if ("lymphocytes_abs" in values && "wbc" in values) setOf("lymphocyte_pct") else emptySet())
        val missing = PhenoAge.REQUIRED.filter { it !in present }
        return Values(
            bodyFatPct = scaleMedian("body_fat")?.takeIf { it in 3.0..70.0 },
            visceralFat = scaleMedian("visceral_fat")?.takeIf { it in 1.0..59.0 },
            leanMassKg = lean?.takeIf { it in 20.0..150.0 },
            heightCm = heightCm?.takeIf { it > 0 },
            female = female,
            phenoAge = partial?.let { ageYears + it.gapYears },
            bloodRecency = if (partial != null) recency else 0.0,
            bloodTakenAt = takenAt,
            phenoMissing = missing,
            bloodGapYears = partial?.gapYears,
            bloodCoverage = partial?.coverage ?: 0.0,
            bloodUsed = partial?.used.orEmpty(),
            bloodSubstitutes = partial?.let { p -> subs.filterKeys { it in p.used } }.orEmpty(),
            bloodOutOfRange = PhenoAge.outOfRange(values),
            lastScaleAt = lastScale,
        )
    }

    /** Red / amber / green for "upload your scale report weekly": green ≤ 7 days, amber 8–14, red after that or never. */
    fun scaleStatus(lastScaleAt: Long?, nowSec: Long): Int {
        if (lastScaleAt == null) return 2
        val days = (nowSec - lastScaleAt) / 86_400.0
        return when {
            days <= 7.5 -> 0
            days <= 14.5 -> 1
            else -> 2
        }
    }
}
