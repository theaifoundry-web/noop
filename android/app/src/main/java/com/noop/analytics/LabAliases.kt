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
        // Stand-ins for Blood Age: HbA1c for fasting glucose, eGFR for creatinine.
        a("hba1c", "hba1c", "hb_a1c", "a1c", "hemoglobin_a1c", "haemoglobin_a1c", "glycated_hemoglobin", "glycated_haemoglobin",
            "glycosylated_hemoglobin", "glycosylated_haemoglobin", "glycated_hb", "hba1c_glycated_hemoglobin", "hba1c_ngsp", "hba1c_ifcc")
        a("egfr", "egfr", "e_gfr", "estimated_gfr", "gfr_estimated", "egfr_ckd_epi", "estimated_glomerular_filtration_rate", "egfr_ckd_epi_2021")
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
        // Last resort: word-based matching for the nine Blood Age markers, so names like
        // "Fasting Blood Sugar (FBS)", "Glucose - Fasting, Plasma" or "Albumin, Serum (BCG)" still count.
        for (cand in listOf(snake(name), snake(rawKey.removePrefix("custom:")))) {
            if (cand.isEmpty()) continue
            fuzzy(cand, unit)?.let { return it }
        }
        return null
    }

    /**
     * Word-based fallback for the Blood Age markers only. Anything that names a ratio, a urine test or a
     * related-but-different marker is excluded, so "Albumin/Globulin ratio", "Urine microalbumin",
     * "Creatinine clearance", "Post-prandial glucose" and "RDW-SD" never pass for the real thing.
     */
    internal fun fuzzy(cand: String, unit: String): String? {
        val words = cand.split('_').filter { it.isNotEmpty() }.toSet()
        fun has(vararg w: String) = w.any { it in words }
        val excluded = has("ratio", "urine", "urinary", "micro", "microalbumin", "globulin", "clearance", "egfr", "bun",
            "post", "pp", "ppbs", "random", "rbs", "prandial", "hba1c", "a1c", "average", "estimated", "sd", "ag")
        if (excluded) return null
        return when {
            has("albumin") -> "albumin"
            has("creatinine") -> "creatinine"
            has("alkaline") && words.any { it.startsWith("phosph") } -> "alp"
            (has("glucose", "sugar")) && has("fasting", "fbs", "fpg", "f") -> "fasting_glucose"
            has("fbs", "fpg") -> "fasting_glucose"
            has("crp", "hscrp") || (has("reactive") && has("protein")) -> "crp"
            has("mcv") || (has("corpuscular", "cell") && has("volume") && has("mean")) -> "mcv"
            has("rdw") || (has("distribution") && has("width")) -> if (unit.lowercase(Locale.US).contains("fl")) null else "rdw"
            has("lymphocyte", "lymphocytes") ->
                if (has("absolute", "abs", "count") || (unit.isNotBlank() && !unit.contains("%"))) "lymphocytes_abs" else "lymphocyte_pct"
            has("wbc", "tlc") || (has("leucocyte", "leukocyte", "leucocytes", "leukocytes") && !has("differential")) ||
                (has("white") && has("cell", "cells")) -> "wbc"
            else -> null
        }
    }

    private fun refine(key: String, unit: String): String =
        if (key == "lymphocyte_pct" && unit.isNotBlank() && !unit.contains("%")) "lymphocytes_abs" else key
}
