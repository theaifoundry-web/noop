package com.noop.analytics

import com.noop.data.LabMarkerRow
import com.noop.data.WhoopRepository

/** Fork: reads the Lab Book (blood + body measurements) and builds [BodyExtras.Values]. */
object BodyExtrasLoader {
    /** The Lab Book is user-global and lives under the canonical id (see LabBookScreen). */
    const val LAB_DEVICE_ID = "my-whoop"

    private val BLOOD_AGE_KEYS = PhenoAge.REQUIRED.toSet() + "lymphocytes_abs"

    suspend fun labRows(repo: WhoopRepository): List<LabMarkerRow> = normalise(buildList {
        addAll(repo.labMarkersByCategory(LAB_DEVICE_ID, LabMarkerCategory.BLOOD_PANEL.raw))
        addAll(repo.labMarkersByCategory(LAB_DEVICE_ID, LabMarkerCategory.BODY_MEASUREMENT.raw))
        addAll(repo.labMarkersByCategory(LAB_DEVICE_ID, LabMarkerCategory.OTHER.raw))
    })

    /**
     * Folds custom markers that are really Blood Age inputs ("serum_creatinine", "alkaline_phosphatase",
     * "glucose_fasting", ...) onto their catalog keys and converts Blood Age values to the units PhenoAge
     * needs. A value whose unit can't be converted is dropped from the calculation rather than guessed.
     * Plain "glucose" stands in for fasting glucose only when no fasting value exists.
     */
    fun normalise(rows: List<LabMarkerRow>): List<LabMarkerRow> {
        val out = ArrayList<LabMarkerRow>(rows.size)
        val plainGlucose = ArrayList<LabMarkerRow>()
        for (r in rows) {
            val known = MarkerCatalog.definition(r.markerKey) != null
            val key = if (known) r.markerKey else (LabAliases.canonicalKey(r.markerKey, "", r.unit) ?: r.markerKey)
            if (!known && LabAliases.snake(r.markerKey) in LabAliases.PLAIN_GLUCOSE) { plainGlucose += r; continue }
            // HbA1c and eGFR stand in for fasting glucose and creatinine; BodyExtras reads their units itself.
            if (key == "hba1c" || key == "egfr") { out += r.copy(markerKey = key); continue }
            if (key !in BLOOD_AGE_KEYS) { out += r; continue }
            val v = r.value
            if (v == null) { out += r.copy(markerKey = key); continue }
            val conv = LabUnits.toCanonical(key, v, r.unit) ?: continue
            out += r.copy(markerKey = key, value = conv, unit = LabUnits.CANONICAL[key] ?: r.unit)
        }
        if (out.none { it.markerKey == "fasting_glucose" && it.value != null }) {
            for (g in plainGlucose) {
                val v = g.value ?: continue
                val conv = LabUnits.toCanonical("fasting_glucose", v, g.unit) ?: continue
                out += g.copy(markerKey = "fasting_glucose", value = conv, unit = "mmol/L")
            }
        } else out += plainGlucose
        return out
    }

    suspend fun load(repo: WhoopRepository, nowSec: Long, heightCm: Double?, sex: String, ageYears: Double): BodyExtras.Values? =
        runCatching {
            BodyExtras.fromRows(labRows(repo), nowSec, heightCm, sex.lowercase() == "female", ageYears)
        }.getOrNull()
}
