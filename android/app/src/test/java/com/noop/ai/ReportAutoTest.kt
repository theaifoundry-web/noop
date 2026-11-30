package com.noop.ai

import com.noop.data.LabMarkerRow
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Fork: the Coach's paperclip names the report kind first, then saves through the Lab Book path. */
class ReportAutoTest {
    @Test fun kindOf_readsTheModelsLabel() {
        assertEquals(ReportExtractor.Kind.BLOOD, ReportExtractor.kindOf(JSONObject().put("report_kind", "blood")))
        assertEquals(ReportExtractor.Kind.SCALE, ReportExtractor.kindOf(JSONObject().put("report_kind", " Scale ")))
        assertNull(ReportExtractor.kindOf(JSONObject().put("report_kind", "other")))
        assertNull(ReportExtractor.kindOf(JSONObject()))
    }

    @Test fun autoDetectedReportParsesLikeTheLabBookUpload() {
        val inp = JSONObject().put("report_kind", "blood").put("report_date", "2026-11-12")
            .put("values", JSONArray().put(JSONObject().put("key", "ldl").put("name", "LDL").put("value", 3.1).put("unit", "mmol/L")))
        val r = ReportExtractor.parse("abc", ReportExtractor.kindOf(inp)!!, inp)
        assertEquals(LocalDate.of(2026, 11, 12), r.day)
        assertEquals("ldl", r.drafts.single().key)
    }

    @Test fun coachMessage_listsWhatWasSaved() {
        val rows = listOf(
            LabMarkerRow(id = "a", deviceId = "my-whoop", markerKey = "ldl", category = "bloodPanel", day = "2026-11-12",
                takenAt = 0L, value = 3.1, unit = "mmol/L", source = "ai-blood:x", referenceText = "<3.0"),
            LabMarkerRow(id = "b", deviceId = "my-whoop", markerKey = "esr", category = "bloodPanel", day = "2026-11-12",
                takenAt = 0L, valueText = "Negative", unit = "", source = "ai-blood:x"),
        )
        val m = ReportExtractor.coachMessage(ReportExtractor.Kind.BLOOD, LocalDate.of(2026, 11, 12), rows, skipped = 2)
        assertTrue(m.startsWith("[Report saved to Lab Book] My blood test report from 2026-11-12: 2 values saved (2 more were already saved"))
        assertTrue(m, m.contains(": 3.1 mmol/L (range <3.0)"))
        assertTrue(m, m.contains("- esr: Negative\n"))
    }
}
