package com.noop.analytics

import java.util.Locale

/**
 * Fork: maps the many ways labs print a marker name ("Serum Creatinine", "Glucose Fasting (FBS)",
 * "Alkaline Phosphatase", "Total Leucocyte Count") onto NOOP's catalog keys, so a value the AI saved as a
 * custom marker still feeds Blood Age. Exact catalog keys pass through unchanged.
 */
object LabAliases {
    private val ALIASES: Map<String, String> = buildMap {
        fun a(key: String, vararg names: String) { names.forEach { put(it, key) } }
        a("albumin", "albumin", "serum_albumin", "albumin_serum", "alb", "s_albumin", "albumin_bcg")
        a("creatinine", "creatinine", "serum_creatinine", "creatinine_serum", "s_creatinine", "creat", "creatinine_enzymatic", "creatinine_jaffe")
        a("fasting_glucose", "fasting_glucose", "glucose_fasting", "fasting_blood_sugar", "fbs", "fasting_plasma_glucose", "fpg",
            "blood_glucose_fasting", "plasma_glucose_fasting", "fasting_blood_glucose", "glucose_fasting_fbs", "fasting_sugar",
            "blood_sugar_fasting", "glucose_f", "fbg", "glucose_fasting_plasma", "fasting_glucose_plasma")
        a("alp", "alp", "alkaline_phosphatase", "alk_phos", "alkaline_phosphatase_alp", "serum_alkaline_phosphatase", "alp_alkaline_phosphatase",
            "alkaline_phosphate", "alkp", "s_alkaline_phosphatase")
        a("crp", "crp", "c_reactive_protein", "hs_crp", "hscrp", "crp_quantitative", "high_sensitivity_crp", "c_reactive_protein_crp",
            "hs_c_reactive_protein", "crp_hs", "quantitative_crp")
        a("lymphocyte_pct", "lymphocyte_pct", "lymphocytes_pct", "lymphocyte_percentage", "lymphocytes_percentage", "lymphocytes_percent")
        a("lymphocytes_abs", "lymphocytes_abs", "absolute_lymphocyte_count", "alc", "lymphocytes_absolute", "absolute_lymphocytes")
        a("mcv", "mcv", "mean_corpuscular_volume", "mean_cell_volume")
        a("rdw", "rdw", "rdw_cv", "red_cell_distribution_width", "rdw_cv_pct", "red_cell_distribution_width_cv", "rdw_cv_percent")
        a("wbc", "wbc", "total_leucocyte_count", "total_leukocyte_count", "tlc", "total_wbc_count", "white_blood_cell_count", "wbc_count",
            "leukocytes", "leucocytes", "white_blood_cells", "total_white_blood_cell_count", "wbc_total")
    }

    /** Glucose without "fasting" in the name. Used for Blood Age only when no fasting value exists. */
    val PLAIN_GLUCOSE = setOf("glucose", "blood_glucose", "plasma_glucose", "blood_sugar", "glucose_plasma", "serum_glucose")

    fun snake(s: String): String = s.lowercase(Locale.US).replace("µ", "u").replace(Regex("[^a-z0-9]+"), "_").trim('_')

    /** The catalog key for a raw key or printed name, or null when it's not one NOOP knows. */
    fun canonicalKey(rawKey: String, name: String = "", unit: String = ""): String? {
        for (cand in listOf(snake(rawKey.removePrefix("custom:")), snake(name))) {
            if (cand.isEmpty()) continue
            if (MarkerCatalog.definition(cand) != null) return cand
            ALIASES[cand]?.let { return refine(it, unit) }
            // Strip common prefixes/suffixes: "serum_", "s_", "_level", "_test", "_value".
            val trimmed = cand.removePrefix("serum_").removePrefix("s_").removePrefix("plasma_")
                .removeSuffix("_level").removeSuffix("_test").removeSuffix("_value").removeSuffix("_serum")
            if (MarkerCatalog.definition(trimmed) != null) return trimmed
            ALIASES[trimmed]?.let { return refine(it, unit) }
            // "Lymphocytes" printed as a bare name: a % unit means the percentage, a count unit the absolute.
            if (trimmed == "lymphocytes" || trimmed == "lymphocyte") {
                return if (unit.contains("%")) "lymphocyte_pct" else if (unit.isNotBlank()) "lymphocytes_abs" else "lymphocyte_pct"
            }
        }
        return null
    }

    private fun refine(key: String, unit: String): String =
        if (key == "lymphocyte_pct" && unit.isNotBlank() && !unit.contains("%")) "lymphocytes_abs" else key
}
