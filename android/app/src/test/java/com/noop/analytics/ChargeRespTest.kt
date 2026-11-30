package com.noop.analytics

import com.noop.data.DailyMetric
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins [ChargeResp.resolve], the one rule for which breathing rate Charge scores a night with: the night's
 * own, else the newest from the [ChargeResp.carryDays] nights before, never an older or a later one.
 */
class ChargeRespTest {

    @Test fun theNightsOwnReadingWins() {
        val r = ChargeResp.resolve("2026-11-30", mapOf("2026-11-29" to 13.3, "2026-11-30" to 15.0))
        assertEquals(ChargeResp.Reading("2026-11-30", 15.0), r)
        assertFalse(r!!.carriedFor("2026-11-30"))
    }

    @Test fun aDeclinedNightCarriesLastNightsReading() {
        val r = ChargeResp.resolve("2026-11-30", mapOf("2026-11-29" to 13.3, "2026-11-30" to null))
        assertEquals(ChargeResp.Reading("2026-11-29", 13.3), r)
        assertTrue(r!!.carriedFor("2026-11-30"))
    }

    @Test fun theNewestOfTheCarryWindowIsUsed() {
        val r = ChargeResp.resolve("2026-11-30", mapOf("2026-11-28" to 14.0, "2026-11-29" to 14.6))
        assertEquals("2026-11-29", r!!.day)
    }

    @Test fun twoNightsBackIsTheLimit() {
        assertEquals(14.0, ChargeResp.resolve("2026-11-30", mapOf("2026-11-28" to 14.0))!!.bpm, 0.0)
        assertNull(ChargeResp.resolve("2026-11-30", mapOf("2026-11-27" to 14.0)))
    }

    @Test fun aLaterDayIsNeverUsed() {
        assertNull(ChargeResp.resolve("2026-11-30", mapOf("2026-12-01" to 14.0)))
    }

    @Test fun anImplausibleReadingIsSkipped() {
        val r = ChargeResp.resolve("2026-11-30", mapOf("2026-11-28" to 14.0, "2026-11-29" to 40.0, "2026-11-30" to Double.NaN))
        assertEquals("2026-11-28", r!!.day)
    }

    @Test fun anUnparseableDayNeverCarries() {
        assertNull(ChargeResp.resolve("not-a-day", mapOf("2026-11-29" to 14.0)))
    }

    @Test fun rowsLetTheFirstReadingForADayWin() {
        val rows = listOf(
            DailyMetric(deviceId = "a", day = "2026-11-30"),
            DailyMetric(deviceId = "b", day = "2026-11-29", respRateBpm = 13.3),
            DailyMetric(deviceId = "c", day = "2026-11-29", respRateBpm = 14.9),
        )
        assertEquals(ChargeResp.Reading("2026-11-29", 13.3), ChargeResp.resolveFromRows("2026-11-30", rows))
    }
}
