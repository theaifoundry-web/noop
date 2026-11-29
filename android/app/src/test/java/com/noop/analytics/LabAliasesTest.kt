package com.noop.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LabAliasesTest {
    @Test fun foldsCommonLabSpellings() {
        assertEquals("creatinine", LabAliases.canonicalKey("custom:serum_creatinine"))
        assertEquals("fasting_glucose", LabAliases.canonicalKey("custom:glucose_fasting"))
        assertEquals("fasting_glucose", LabAliases.canonicalKey("custom:x", "Glucose Fasting (FBS)".let { "fasting blood sugar" }))
        assertEquals("alp", LabAliases.canonicalKey("", "Alkaline Phosphatase"))
        assertEquals("wbc", LabAliases.canonicalKey("custom:total_leucocyte_count"))
        assertEquals("albumin", LabAliases.canonicalKey("custom:s_albumin"))
        assertEquals("crp", LabAliases.canonicalKey("custom:hs_crp"))
        assertEquals("rdw", LabAliases.canonicalKey("custom:rdw_cv"))
        assertEquals("lymphocyte_pct", LabAliases.canonicalKey("custom:lymphocytes", unit = "%"))
        assertEquals("lymphocytes_abs", LabAliases.canonicalKey("custom:lymphocytes", unit = "10^3/µL"))
        assertEquals("albumin", LabAliases.canonicalKey("albumin"))
        assertNull(LabAliases.canonicalKey("custom:esr"))
    }

    @Test fun matchesLooserPrintedNamesButNotLookalikes() {
        assertEquals("fasting_glucose", LabAliases.canonicalKey("custom:x", "Fasting Blood Sugar (FBS)"))
        assertEquals("fasting_glucose", LabAliases.canonicalKey("custom:x", "Glucose - Fasting, Plasma"))
        assertEquals("albumin", LabAliases.canonicalKey("custom:x", "Albumin, Serum (BCG method)"))
        assertEquals("alp", LabAliases.canonicalKey("custom:x", "Alkaline Phosphatase (ALP), Serum"))
        assertEquals("creatinine", LabAliases.canonicalKey("custom:x", "Creatinine, Serum (Enzymatic)"))
        assertEquals("rdw", LabAliases.canonicalKey("custom:x", "Red Cell Distribution Width (RDW-CV)", "%"))
        // Lookalikes that must NOT count as a Blood Age input.
        assertNull(LabAliases.canonicalKey("custom:x", "Albumin/Globulin Ratio"))
        assertNull(LabAliases.canonicalKey("custom:x", "Urine Microalbumin"))
        assertNull(LabAliases.canonicalKey("custom:x", "Creatinine Clearance"))
        assertNull(LabAliases.canonicalKey("custom:x", "Post Prandial Blood Sugar"))
        assertNull(LabAliases.canonicalKey("custom:x", "RDW-SD", "fL"))
        assertNull(LabAliases.canonicalKey("custom:x", "Neutrophil Lymphocyte Ratio"))
    }

    @Test fun convertsIndianLabUnits() {
        assertEquals(7.2, LabUnits.toCanonical("wbc", 7200.0, "cells/cumm")!!, 1e-9)
        assertEquals(7.2, LabUnits.toCanonical("wbc", 7.2, "10^3/mm3")!!, 1e-9)
        assertEquals(80.0, LabUnits.toCanonical("alp", 80.0, "IU/L")!!, 1e-9)
        assertEquals(45.0, LabUnits.toCanonical("albumin", 4.5, "gm/dL")!!, 1e-9)
        assertTrue(LabUnits.toCanonical("fasting_glucose", 90.0, "mg/dL")!! in 4.9..5.1)
    }
}
