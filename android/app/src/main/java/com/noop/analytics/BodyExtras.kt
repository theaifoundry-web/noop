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
 * - Blood (PhenoAge, Levine 2018): each year of PhenoAge above your age carries a 1.09 hazard ratio. Blood
 *   markers partly overlap what the band already sees (fitness, weight), so the term counts at 60%, and it
 *   fades out as the test gets old: full weight for 6 months, nothing after 18 months.
 *
 * Home bio-impedance scales are noisy (±3–5 points body fat), so scale values use the median of the
 * readings from the last 60 days, and readings older than that are ignored.
 */
object BodyExtras {

    const val SCALE_WINDOW_DAYS = 60
    const val BLOOD_FULL_DAYS = 183
    const val BLOOD_ZERO_DAYS = 548
    const val BLOOD_WEIGHT = 0.6
    /** The nine PhenoAge markers must come from draws within this many days of each other. */
    const val PANEL_SPREAD_DAYS = 90

    data class Values(
        val bodyFatPct: Double? = null,
        val visceralFat: Double? = null,
        val leanMassKg: Double? = null,
        val heightCm: Double? = null,
        val female: Boolean = false,
        /** PhenoAge in years and how much it still counts (0..1, from the test's age). */
        val phenoAge: Double? = null,
        val bloodRecency: Double = 0.0,
        val bloodTakenAt: Long? = null,
        /** PhenoAge markers we don't have yet (for the "add these to get a blood age" hint). */
        val phenoMissing: List<String> = PhenoAge.REQUIRED,
        val lastScaleAt: Long? = null,
    ) {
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
        val p = v.phenoAge
        if (p != null && v.bloodRecency > 0.0 && chronoAge > 0) {
            val accel = (p - chronoAge).coerceIn(-15.0, 15.0)
            add(VitalityEngine.Contribution("blood", "Blood markers (blood age)", accel * ln(PhenoAge.HR_PER_YEAR) * BLOOD_WEIGHT * v.bloodRecency))
        }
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

        // Blood: latest numeric value per PhenoAge marker, all within PANEL_SPREAD_DAYS of each other.
        val latest = HashMap<String, LabMarkerRow>()
        for (r in rows) {
            if (r.value == null) continue
            if (r.markerKey !in PhenoAge.REQUIRED && r.markerKey != "lymphocytes_abs") continue
            val cur = latest[r.markerKey]
            if (cur == null || r.takenAt > cur.takenAt) latest[r.markerKey] = r
        }
        val missing = PhenoAge.missing(latest.keys)
        var pheno: Double? = null
        var recency = 0.0
        var takenAt: Long? = null
        if (missing.isEmpty()) {
            val used = latest.values.toList()
            val spread = (used.maxOf { it.takenAt } - used.minOf { it.takenAt }) / 86_400.0
            if (spread <= PANEL_SPREAD_DAYS) {
                val panel = PhenoAge.panelFrom(latest.mapValues { it.value.value!! })
                pheno = panel?.let { PhenoAge.compute(it, ageYears) }
                val oldest = used.minOf { it.takenAt }
                takenAt = used.maxOf { it.takenAt }
                recency = bloodRecency((nowSec - oldest) / 86_400.0)
            }
        }
        return Values(
            bodyFatPct = scaleMedian("body_fat")?.takeIf { it in 3.0..70.0 },
            visceralFat = scaleMedian("visceral_fat")?.takeIf { it in 1.0..59.0 },
            leanMassKg = lean?.takeIf { it in 20.0..150.0 },
            heightCm = heightCm?.takeIf { it > 0 },
            female = female,
            phenoAge = pheno,
            bloodRecency = if (pheno != null) recency else 0.0,
            bloodTakenAt = takenAt,
            phenoMissing = missing,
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
