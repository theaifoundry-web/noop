package com.noop.analytics

import com.noop.data.LabMarkerRow
import com.noop.data.WhoopRepository

/** Fork: reads the Lab Book (blood + body measurements) and builds [BodyExtras.Values]. */
object BodyExtrasLoader {
    /** The Lab Book is user-global and lives under the canonical id (see LabBookScreen). */
    const val LAB_DEVICE_ID = "my-whoop"

    suspend fun labRows(repo: WhoopRepository): List<LabMarkerRow> = buildList {
        addAll(repo.labMarkersByCategory(LAB_DEVICE_ID, LabMarkerCategory.BLOOD_PANEL.raw))
        addAll(repo.labMarkersByCategory(LAB_DEVICE_ID, LabMarkerCategory.BODY_MEASUREMENT.raw))
    }

    suspend fun load(repo: WhoopRepository, nowSec: Long, heightCm: Double?, sex: String, ageYears: Double): BodyExtras.Values? =
        runCatching {
            BodyExtras.fromRows(labRows(repo), nowSec, heightCm, sex.lowercase() == "female", ageYears)
        }.getOrNull()
}
