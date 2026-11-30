package com.noop.analytics


import com.noop.data.LabMarkerRow
import org.junit.Assert.*
import org.junit.Test
class BodyExtrasTest {
    @Test fun phenoTypical() {
        val p = PhenoAge.Panel(45.0, 80.0, 5.0, 1.0, 30.0, 90.0, 13.0, 70.0, 6.0)
        val a = PhenoAge.compute(p, 40.0)!!
        
        assertTrue(a in 25.0..45.0)
        val worse = PhenoAge.compute(p.copy(crpMgL = 10.0, rdwPct = 15.0, glucoseMmolL = 7.0), 40.0)!!
         assertTrue(worse > a + 3)
    }
    @Test fun units() {
        assertEquals(5.0, LabUnits.toCanonical("fasting_glucose", 90.08, "mg/dL")!!, 0.01)
        assertEquals(48.0, LabUnits.toCanonical("hba1c", 6.54, "%")!!, 0.2)
        assertEquals(6.2, LabUnits.toCanonical("wbc", 6.2, "x10^3/uL")!!, 0.001)
        assertEquals(44.0, LabUnits.toCanonical("albumin", 4.4, "g/dL")!!, 0.001)
        assertEquals(79.75, LabUnits.toCanonical("weight", 79.75, "kg")!!, 0.001)
        assertNull(LabUnits.toCanonical("fasting_glucose", 5.0, "furlongs"))
        assertEquals(74.9, LabUnits.toCanonical("vitamin_d", 30.0, "ng/mL")!!, 0.1)
    }
    private fun row(k: String, v: Double, t: Long, src: String = "ai-scale:x") = LabMarkerRow("$k$t", "my-whoop", k, "bodyMeasurement", "d", t, v, null, "", src)
    @Test fun sehajScale() {
        val now = 1_800_000_000L
        val rows = listOf(row("weight", 79.75, now - 86400), row("body_fat", 28.5, now - 86400), row("visceral_fat", 10.0, now - 86400), row("lean_mass", 57.02, now - 86400))
        val v = BodyExtras.fromRows(rows, now, 171.0, false, 26.0)
        val c = BodyExtras.contributions(v, 26.0)
        assertTrue(c.first { it.key == "body_fat" }.lnHazard > 0.08)
        assertEquals(0, BodyExtras.scaleStatus(v.lastScaleAt, now))
        assertEquals(2, BodyExtras.scaleStatus(null, now))
        assertEquals(1, BodyExtras.scaleStatus(now - 10*86400, now))
        assertTrue(v.phenoMissing.size == 9)
        val ins = VitalityEngine.Inputs(chronoAge = 26.0, restingHR = 60.0, bmi = 27.3, sleepHours = 7.0, extras = v)
        assertTrue(VitalityEngine.contributions(ins).none { it.key == "bmi" })
        val ins2 = ins.copy(extras = null)
        assertTrue(VitalityEngine.contributions(ins2).any { it.key == "bmi" })
    }
    @Test fun recency() {
        assertEquals(1.0, BodyExtras.bloodRecency(100.0), 1e-9)
        assertEquals(0.0, BodyExtras.bloodRecency(600.0), 1e-9)
        assertEquals(0.5, BodyExtras.bloodRecency((183+548)/2.0), 0.01)
    }
}
