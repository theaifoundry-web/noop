package com.noop.analytics

import kotlin.math.exp
import kotlin.math.ln

/**
 * Fork: "Phenotypic Age" from a routine blood panel (Levine et al., Aging 2018, "An epigenetic biomarker
 * of aging for lifespan and healthspan"; clinical PhenoAge trained on NHANES III, validated in NHANES IV).
 *
 * Nine blood markers plus age go into a Gompertz mortality model; the 10-year mortality risk is turned
 * back into the age at which an average person has that risk. In NHANES IV each year of PhenoAge above
 * your real age carried about a 9% higher all-cause mortality (hazard ratio 1.09 per year).
 *
 * Inputs in the units the formula was fitted in:
 * albumin g/L, creatinine µmol/L, glucose mmol/L, CRP mg/L (converted to mg/dL inside), lymphocytes %,
 * mean cell volume fL, red cell distribution width %, alkaline phosphatase U/L, white cells 10⁹/L.
 *
 * A wellness estimate, never a diagnosis.
 */
object PhenoAge {

    /** Marker keys (MarkerCatalog) the formula needs. */
    val REQUIRED = listOf("albumin", "creatinine", "fasting_glucose", "crp", "lymphocyte_pct", "mcv", "rdw", "alp", "wbc")

    /** Hazard ratio per year of PhenoAge acceleration (Levine 2018, NHANES IV). */
    const val HR_PER_YEAR = 1.09

    data class Panel(
        val albuminGL: Double,
        val creatinineUmolL: Double,
        val glucoseMmolL: Double,
        val crpMgL: Double,
        val lymphocytePct: Double,
        val mcvFl: Double,
        val rdwPct: Double,
        val alpUL: Double,
        val wbc10e9L: Double,
    )

    /** PhenoAge in years, or null when an input is out of a plausible range (likely a unit mix-up). */
    fun compute(p: Panel, ageYears: Double): Double? {
        if (ageYears <= 0) return null
        if (p.albuminGL !in 15.0..70.0 || p.creatinineUmolL !in 20.0..1500.0 || p.glucoseMmolL !in 2.0..40.0 ||
            p.lymphocytePct !in 1.0..90.0 || p.mcvFl !in 50.0..130.0 || p.rdwPct !in 8.0..30.0 ||
            p.alpUL !in 5.0..1500.0 || p.wbc10e9L !in 0.5..60.0 || p.crpMgL < 0.0) return null
        // CRP below the assay floor is reported as "<0.2" etc.; floor it so ln() stays finite.
        val crpMgDl = (p.crpMgL / 10.0).coerceAtLeast(0.01)
        val xb = -19.907 -
            0.0336 * p.albuminGL +
            0.0095 * p.creatinineUmolL +
            0.1953 * p.glucoseMmolL +
            0.0954 * ln(crpMgDl) -
            0.0120 * p.lymphocytePct +
            0.0268 * p.mcvFl +
            0.3306 * p.rdwPct +
            0.00188 * p.alpUL +
            0.0554 * p.wbc10e9L +
            0.0804 * ageYears
        val gamma = 0.0076927
        val mortality = 1.0 - exp(-exp(xb) * (exp(120.0 * gamma) - 1.0) / gamma)
        if (mortality <= 0.0 || mortality >= 1.0) return null
        val pheno = 141.50225 + ln(-0.00553 * ln(1.0 - mortality)) / 0.090165
        return pheno.takeIf { it.isFinite() }
    }

    /** Build a panel from latest values by marker key (canonical units); null if any is missing. */
    fun panelFrom(values: Map<String, Double>): Panel? {
        val lymphPct = values["lymphocyte_pct"]
            ?: run {
                val abs = values["lymphocytes_abs"]; val w = values["wbc"]
                if (abs != null && w != null && w > 0) abs / w * 100.0 else null
            }
        return Panel(
            albuminGL = values["albumin"] ?: return null,
            creatinineUmolL = values["creatinine"] ?: return null,
            glucoseMmolL = values["fasting_glucose"] ?: return null,
            crpMgL = values["crp"] ?: return null,
            lymphocytePct = lymphPct ?: return null,
            mcvFl = values["mcv"] ?: return null,
            rdwPct = values["rdw"] ?: return null,
            alpUL = values["alp"] ?: return null,
            wbc10e9L = values["wbc"] ?: return null,
        )
    }

    /**
     * Fork: a healthy-average panel, used for markers a test did not include. A missing marker sits at this
     * value, so it neither adds nor takes off years.
     */
    val REFERENCE: Map<String, Double> = mapOf(
        "albumin" to 42.0, "creatinine" to 80.0, "fasting_glucose" to 5.2, "crp" to 2.0, "lymphocyte_pct" to 30.0,
        "mcv" to 90.0, "rdw" to 13.2, "alp" to 70.0, "wbc" to 6.5,
    )

    /**
     * Fork: how much each marker can move PhenoAge, as |coefficient| × a typical between-person spread
     * (albumin 3.5 g/L, creatinine 18 µmol/L, glucose 1 mmol/L, ln CRP 1.1, lymphocytes 7.5 %, MCV 5 fL,
     * RDW 1.1 %, ALP 22 U/L, white cells 1.8). Its share of the total is that marker's share of the panel:
     * RDW about 28%, glucose 15%, creatinine 13%, MCV 10%, albumin 9%, CRP 8%, white cells 8%,
     * lymphocytes 7%, ALP 3%.
     */
    val INFO_WEIGHT: Map<String, Double> = mapOf(
        "albumin" to 0.0336 * 3.5, "creatinine" to 0.0095 * 18.0, "fasting_glucose" to 0.1953 * 1.0, "crp" to 0.0954 * 1.1,
        "lymphocyte_pct" to 0.0120 * 7.5, "mcv" to 0.0268 * 5.0, "rdw" to 0.3306 * 1.1, "alp" to 0.00188 * 22.0, "wbc" to 0.0554 * 1.8,
    )

    /** Fork: plausible range per marker in canonical units; a value outside is treated as a unit mix-up and skipped. */
    private val RANGE: Map<String, ClosedFloatingPointRange<Double>> = mapOf(
        "albumin" to 15.0..70.0, "creatinine" to 20.0..1500.0, "fasting_glucose" to 2.0..40.0, "crp" to 0.0..300.0,
        "lymphocyte_pct" to 1.0..90.0, "mcv" to 50.0..130.0, "rdw" to 8.0..30.0, "alp" to 5.0..1500.0, "wbc" to 0.5..60.0,
    )

    /** Fork: markers present in [values] whose value is outside a plausible range, in [REQUIRED] order. */
    fun outOfRange(values: Map<String, Double>): List<String> =
        REQUIRED.filter { k -> values[k]?.let { !it.isFinite() || it !in RANGE.getValue(k) } ?: false }

    /** Fork: fewest markers that give a blood estimate at all. */
    const val MIN_MARKERS = 2

    data class Partial(
        /** Blood age minus your age, in years (negative = younger). */
        val gapYears: Double,
        /** Share of the full panel's information this test had (0..1), from [INFO_WEIGHT]. */
        val coverage: Double,
        /** Markers that went in, in [REQUIRED] order. */
        val used: List<String>,
        /** Markers that were on the test but outside a plausible range. */
        val outOfRange: List<String>,
    )

    /**
     * Fork: blood age from whatever markers a test has. Missing markers are filled from [REFERENCE], so they
     * count as average. The result is the gap between this panel and the reference panel, plus the reference
     * panel's own gap from your age scaled by [Partial.coverage]; with all nine markers that is exactly
     * PhenoAge minus your age, so adding the last marker never makes the number jump. Null with fewer than
     * [MIN_MARKERS] usable markers.
     */
    fun partial(values: Map<String, Double>, ageYears: Double): Partial? {
        if (ageYears <= 0) return null
        val withLymph = HashMap(values)
        if (withLymph["lymphocyte_pct"] == null) {
            val abs = values["lymphocytes_abs"]; val w = values["wbc"]
            if (abs != null && w != null && w > 0) withLymph["lymphocyte_pct"] = abs / w * 100.0
        }
        val bad = outOfRange(withLymph)
        val good = LinkedHashMap<String, Double>()
        for (k in REQUIRED) { val v = withLymph[k] ?: continue; if (k !in bad) good[k] = v }
        if (good.size < MIN_MARKERS) return null
        val ref = panelFrom(REFERENCE)?.let { compute(it, ageYears) } ?: return null
        val mine = panelFrom(REFERENCE + good)?.let { compute(it, ageYears) } ?: return null
        val coverage = good.keys.sumOf { INFO_WEIGHT.getValue(it) } / INFO_WEIGHT.values.sum()
        val gap = (mine - ref) + coverage * (ref - ageYears)
        return Partial(gap, coverage, good.keys.toList(), bad)
    }

    /** Which required markers are missing from [present] (lymphocyte % counts as present via the absolute count). */
    fun missing(present: Set<String>): List<String> = REQUIRED.filter { k ->
        if (k == "lymphocyte_pct") !(k in present || ("lymphocytes_abs" in present && "wbc" in present)) else k !in present
    }
}
