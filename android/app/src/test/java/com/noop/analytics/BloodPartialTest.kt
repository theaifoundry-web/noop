package com.noop.analytics

import com.noop.data.LabMarkerRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ln

/** Fork: blood age from a partial panel, its stand-ins, and its fixed share of Fitness Age. */
class BloodPartialTest {
    private val full = mapOf(
        "albumin" to 45.0, "creatinine" to 80.0, "fasting_glucose" to 5.0, "crp" to 1.0, "lymphocyte_pct" to 30.0,
        "mcv" to 90.0, "rdw" to 13.0, "alp" to 70.0, "wbc" to 6.0,
    )

    @Test fun fullPanelEqualsPhenoAgeMinusAge() {
        val p = PhenoAge.partial(full, 40.0)!!
        val exact = PhenoAge.compute(PhenoAge.panelFrom(full)!!, 40.0)!! - 40.0
        assertEquals(exact, p.gapYears, 1e-9)
        assertEquals(1.0, p.coverage, 1e-9)
        assertEquals(PhenoAge.REQUIRED, p.used)
    }

    @Test fun missingMarkersCountAsAverageAndLowerCoverage() {
        // A routine panel without fasting glucose, ALP or creatinine still gives a blood age.
        val p = PhenoAge.partial(full - setOf("fasting_glucose", "alp", "creatinine"), 26.0)!!
        assertEquals(0.69, p.coverage, 0.01)
        assertEquals(6, p.used.size)
        // Every marker at the reference value: only the reference panel's own gap, scaled by coverage.
        val ref = PhenoAge.partial(PhenoAge.REFERENCE - "alp", 30.0)!!
        val refAll = PhenoAge.compute(PhenoAge.panelFrom(PhenoAge.REFERENCE)!!, 30.0)!! - 30.0
        assertEquals(refAll * ref.coverage, ref.gapYears, 1e-9)
        // Worse markers read older.
        val worse = PhenoAge.partial(mapOf("rdw" to 15.0, "mcv" to 95.0), 40.0)!!
        assertTrue(worse.gapYears > 3)
    }

    @Test fun tooFewOrOutOfRangeMarkersGiveNothing() {
        assertNull(PhenoAge.partial(mapOf("rdw" to 13.0), 40.0))
        val p = PhenoAge.partial(full + ("albumin" to 4.5), 40.0)!! // g/dL typed as g/L
        assertTrue("albumin" !in p.used)
        assertEquals(listOf("albumin"), PhenoAge.outOfRange(full + ("albumin" to 4.5)))
    }

    @Test fun standIns() {
        assertEquals(5.01, BodyExtras.glucoseFromHba1c(5.4, "%")!!, 0.01)
        assertEquals(7.07, BodyExtras.glucoseFromHba1c(48.0, "mmol/mol")!!, 0.01)
        // CKD-EPI 2021 round trip: creatinine 100 µmol/L, man of 40, gives eGFR 84.18.
        assertEquals(100.0, BodyExtras.creatinineFromEgfr(84.18, 40.0, false)!!, 0.1)
        assertNull(BodyExtras.creatinineFromEgfr(95.0, 40.0, false)) // ">90" carries no number
    }

    private fun row(k: String, v: Double, t: Long, unit: String = "") =
        LabMarkerRow("$k$t", "my-whoop", k, "bloodPanel", "d", t, v, null, unit, "ai-report:x")

    @Test fun fromRowsUsesWhatTheTestHas() {
        val now = 1_800_000_000L
        val t = now - 10 * 86_400L
        val rows = listOf(row("wbc", 6.8, t), row("lymphocyte_pct", 35.0, t), row("mcv", 88.0, t), row("rdw", 13.0, t),
            row("albumin", 45.0, t), row("crp", 0.8, t), row("hba1c", 5.4, t, "%"),
            row("alp", 80.0, now - 400 * 86_400L)) // from an old test: not mixed in
        val v = BodyExtras.fromRows(rows, now, 171.0, false, 26.0)
        assertTrue(v.phenoAge != null)
        assertEquals(mapOf("fasting_glucose" to "hba1c"), v.bloodSubstitutes)
        assertEquals(listOf("creatinine", "alp"), v.phenoMissing)
        assertEquals(7, v.bloodUsed.size)
        assertEquals(0.84, v.bloodCoverage, 0.01)
        assertEquals(BodyExtras.BLOOD_SHARE * v.bloodCoverage, v.bloodWeight, 1e-9)
        assertEquals(t, v.bloodTakenAt)
    }

    @Test fun bloodIsBlendedAtItsShare() {
        val base = VitalityEngine.Inputs(chronoAge = 30.0, restingHR = 70.0, sleepHours = 6.0, steps = 4000.0, bmi = 27.0)
        val noBlood = VitalityEngine.compute(base)!!
        val x = BodyExtras.Values(phenoAge = 40.0, bloodGapYears = 10.0, bloodCoverage = 1.0, bloodRecency = 1.0,
            bloodUsed = PhenoAge.REQUIRED, phenoMissing = emptyList())
        val withBlood = VitalityEngine.compute(base.copy(extras = x))!!
        val w = BodyExtras.BLOOD_SHARE
        val expected = 30.0 + (1 - w) * (noBlood.bodyAge - 30.0) + w * 10.0
        assertEquals(expected, withBlood.bodyAge, 1e-9)
        val blood = withBlood.contributions.first { it.key == "blood" }
        assertEquals(w * 10.0, blood.lnHazard * 0.75 / (ln(2.0) / 8.0), 1e-9)
        // No usable blood test: the other factors carry the full weight, unchanged.
        val empty = VitalityEngine.compute(base.copy(extras = BodyExtras.Values()))!!
        assertEquals(noBlood.bodyAge, empty.bodyAge, 1e-9)
        // An old test fades out.
        val old = VitalityEngine.compute(base.copy(extras = x.copy(bloodRecency = 0.5)))!!
        assertEquals(30.0 + (1 - w / 2) * (noBlood.bodyAge - 30.0) + w / 2 * 10.0, old.bodyAge, 1e-9)
    }
}
