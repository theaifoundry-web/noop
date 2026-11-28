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

    /** Which required markers are missing from [present] (lymphocyte % counts as present via the absolute count). */
    fun missing(present: Set<String>): List<String> = REQUIRED.filter { k ->
        if (k == "lymphocyte_pct") !(k in present || ("lymphocytes_abs" in present && "wbc" in present)) else k !in present
    }
}
