package com.noop.ingest

import com.noop.data.DailyMetric
import com.noop.ui.vitalReadingSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the Health Connect relabel: a vitals-only row Health Connect wrote under the WHOOP id is shown as
 * "Health Connect" in a vital's readings list, while a real WHOOP row keeps the WHOOP label.
 */
class HealthConnectBackfillLabelTest {

    private val whoop = "my-whoop"

    @Test fun aVitalsOnlyWhoopRowIsABackfill() {
        val row = DailyMetric(deviceId = whoop, day = "2026-11-20", restingHr = 68, avgHrv = 61.0, respRateBpm = 14.2)
        assertTrue(HealthConnectImporter.isBackfillRow(row))
        assertEquals(HealthConnectImporter.HC_DEVICE, vitalReadingSource(row))
    }

    @Test fun aRowWithSleepStagesOrScoresIsNot() {
        val staged = DailyMetric(deviceId = whoop, day = "2026-11-20", avgHrv = 61.0, deepMin = 80.0)
        val scored = DailyMetric(deviceId = whoop, day = "2026-11-20", avgHrv = 61.0, recovery = 55.0)
        assertFalse(HealthConnectImporter.isBackfillRow(staged))
        assertFalse(HealthConnectImporter.isBackfillRow(scored))
        assertEquals(whoop, vitalReadingSource(scored))
    }

    @Test fun anotherDevicesRowKeepsItsId() {
        val row = DailyMetric(deviceId = "AA:BB-noop", day = "2026-11-20", avgHrv = 117.0)
        assertFalse(HealthConnectImporter.isBackfillRow(row))
        assertEquals("AA:BB-noop", vitalReadingSource(row))
    }
}
