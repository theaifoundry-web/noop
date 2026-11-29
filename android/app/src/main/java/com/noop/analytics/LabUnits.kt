package com.noop.analytics

import java.util.Locale

/**
 * Fork: converts a value read off a lab or smart-scale report into the unit NOOP stores for that marker
 * (MarkerCatalog canonical units). Returns null when the unit is unknown for that marker, so the review
 * screen can flag it instead of saving a wrong number.
 */
object LabUnits {

    /** Canonical unit per marker key. Keys not listed keep whatever unit the report used. */
    val CANONICAL: Map<String, String> = mapOf(
        "total_cholesterol" to "mmol/L", "ldl" to "mmol/L", "hdl" to "mmol/L", "triglycerides" to "mmol/L",
        "fasting_glucose" to "mmol/L", "hba1c" to "mmol/mol", "ferritin" to "µg/L", "iron" to "µmol/L",
        "transferrin_saturation" to "%", "haemoglobin" to "g/L", "vitamin_d" to "nmol/L", "vitamin_b12" to "ng/L",
        "folate" to "µg/L", "tsh" to "mIU/L", "free_t4" to "pmol/L", "crp" to "mg/L", "egfr" to "mL/min/1.73m²",
        "creatinine" to "µmol/L", "alt" to "U/L", "ast" to "U/L", "ggt" to "U/L", "sodium" to "mmol/L",
        "potassium" to "mmol/L", "albumin" to "g/L", "alp" to "U/L", "lymphocyte_pct" to "%",
        "lymphocytes_abs" to "10⁹/L", "mcv" to "fL", "rdw" to "%", "wbc" to "10⁹/L", "apob" to "g/L",
        "urea" to "mmol/L", "uric_acid" to "µmol/L", "testosterone" to "nmol/L", "cortisol" to "nmol/L",
        "magnesium" to "mmol/L", "calcium" to "mmol/L", "platelets" to "10⁹/L", "rbc" to "10¹²/L",
        "haematocrit" to "%", "insulin" to "mIU/L",
        // Smart scale
        "weight" to "kg", "body_fat" to "%", "bmi" to "kg/m²", "fat_mass" to "kg", "muscle_mass" to "kg",
        "muscle_rate" to "%", "lean_mass" to "kg", "body_water" to "%", "protein_mass" to "kg", "protein_pct" to "%",
        "bone_mass" to "kg", "bmr" to "kcal", "visceral_fat" to "level", "subcutaneous_fat" to "%",
        "metabolic_age" to "years", "skeletal_muscle_pct" to "%",
    )

    private fun norm(u: String): String = u.trim().lowercase(Locale.US)
        .replace("μ", "µ").replace("mcg", "µg").replace("ug", "µg").replace("umol", "µmol").replace("uiu", "µiu").replace("uu/", "µu/").replace("/ul", "/µl").replace("cumm", "mm3").replace("mm³", "mm3").replace("gm/", "g/").replace("gms/", "g/")
        .replace(" ", "").replace("×", "x").replace("^", "")

    /** Convert [value] in [unit] to the canonical unit for [key]. */
    fun toCanonical(key: String, value: Double, unit: String): Double? {
        val canon = CANONICAL[key] ?: return value
        val u = norm(unit)
        val c = norm(canon)
        if (u.isEmpty() || u == c) return value
        // Count units: 10^9/L, 10^3/µL, x10E9/L, K/µL and "thousand/µL" are all the same number.
        val countUnits = setOf("109/l", "x109/l", "103/µl", "x103/µl", "k/µl", "thou/µl", "x10e9/l", "10e9/l", "10*9/l", "x10*9/l", "10³/µl", "10⁹/l", "x10⁹/l", "giga/l", "g/l*")
        if (c == "10⁹/l" && u in countUnits) return value
        if (c == "10⁹/l" && u in setOf("103/mm3", "x103/mm3", "thou/mm3", "10³/mm3", "k/mm3")) return value
        if (c == "10⁹/l" && (u == "cells/µl" || u == "/µl" || u == "/mm3" || u == "cells/mm3")) return value / 1000.0
        return when (key) {
            "fasting_glucose" -> if (u == "mg/dl") value / 18.016 else null
            "total_cholesterol", "ldl", "hdl" -> if (u == "mg/dl") value / 38.67 else null
            "triglycerides" -> if (u == "mg/dl") value / 88.57 else null
            "hba1c" -> if (u == "%" || u == "%ngsp" || u == "%dcct") (value - 2.15) * 10.929 else null
            "creatinine" -> if (u == "mg/dl") value * 88.42 else null
            "albumin" -> if (u == "g/dl") value * 10.0 else null
            "crp" -> when (u) { "mg/dl" -> value * 10.0; "µg/ml" -> value; else -> null }
            "haemoglobin" -> when (u) { "g/dl" -> value * 10.0; "mmol/l" -> value * 16.11; else -> null }
            "vitamin_d" -> if (u == "ng/ml" || u == "µg/l") value * 2.496 else null
            "vitamin_b12" -> when (u) { "pg/ml" -> value; "pmol/l" -> value * 1.355; else -> null }
            "ferritin" -> if (u == "ng/ml") value else null
            "folate" -> when (u) { "ng/ml" -> value; "nmol/l" -> value / 2.266; else -> null }
            "iron" -> if (u == "µg/dl") value * 0.1791 else null
            "free_t4" -> if (u == "ng/dl") value * 12.87 else null
            "tsh" -> if (u == "µiu/ml" || u == "µu/ml" || u == "miu/l") value else null
            "urea" -> if (u == "mg/dl") value * 0.357 else null   // BUN mg/dL → urea mmol/L
            "uric_acid" -> if (u == "mg/dl") value * 59.48 else null
            "testosterone" -> if (u == "ng/dl") value * 0.0347 else null
            "cortisol" -> if (u == "µg/dl") value * 27.59 else null
            "calcium" -> if (u == "mg/dl") value * 0.2495 else null
            "magnesium" -> if (u == "mg/dl") value * 0.4114 else null
            "apob" -> if (u == "mg/dl") value / 100.0 else null
            "insulin" -> if (u == "µiu/ml" || u == "µu/ml") value else null
            "haematocrit", "lymphocyte_pct", "rdw", "transferrin_saturation" -> if (u == "l/l" || u == "fraction") value * 100.0 else null
            "rbc" -> if (u == "106/µl" || u == "x106/µl" || u == "m/µl" || u == "mil/µl") value else null
            "mcv" -> if (u == "µm3" || u == "fl") value else null
            "weight", "muscle_mass", "lean_mass", "fat_mass", "bone_mass", "protein_mass" -> when (u) {
                "lb", "lbs" -> value * 0.45359237
                "jin" -> value * 0.5   // Chinese scales sometimes show 斤
                "st" -> value * 6.35029
                else -> null
            }
            "bmr" -> if (u == "kj") value / 4.184 else null
            "visceral_fat" -> value   // a unitless index; any label is fine
            "alt", "ast", "ggt", "alp" -> if (u in setOf("iu/l", "u/l", "units/l", "ui/l", "iu/litre")) value else null
            else -> null
        }
    }
}
