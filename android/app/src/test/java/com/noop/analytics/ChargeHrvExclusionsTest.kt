package com.noop.analytics

import com.noop.data.DailyMetric
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Pins the leave-a-night-out-of-Charge funnel and that the dashboard's baseline resolve honours it. */
class ChargeHrvExclusionsTest {

    @After fun clear() = ChargeHrvExclusions.set(emptySet())

    @Test fun anExcludedNightHasNoHrvForCharge() {
        ChargeHrvExclusions.set(setOf("2026-11-25"))
        assertTrue(ChargeHrvExclusions.isExcluded("2026-11-25"))
        assertNull(ChargeHrvExclusions.hrvForCharge("2026-11-25", 60.0))
        assertEquals(110.0, ChargeHrvExclusions.hrvForCharge("2026-11-26", 110.0)!!, 0.0)
    }

    @Test fun theSetIsACopy() {
        val src = mutableSetOf("2026-11-25")
        ChargeHrvExclusions.set(src)
        src.add("2026-11-26")
        assertFalse(ChargeHrvExclusions.isExcluded("2026-11-26"))
    }

    @Test fun excludedNightsDropOutOfTheResolvedHrvBaseline() {
        val anchor = LocalDate.parse("2026-11-30")
        // Ten own nights at 110 ms, plus three junk nights at 55 ms.
        val own = (1..10).map { DailyMetric(deviceId = "w-noop", day = anchor.minusDays(it.toLong()).toString(), avgHrv = 110.0) } +
            (11..13).map { DailyMetric(deviceId = "w-noop", day = anchor.minusDays(it.toLong()).toString(), avgHrv = 55.0) }
        val before = ChargeBaselines.resolve(emptyList(), own, anchor.toString(), 0.0, 0.0).hrv
        ChargeHrvExclusions.set((11..13).map { anchor.minusDays(it.toLong()).toString() }.toSet())
        val after = ChargeBaselines.resolve(emptyList(), own, anchor.toString(), 0.0, 0.0).hrv
        assertEquals(13, before.nValid)
        assertEquals(10, after.nValid)
        assertTrue("junk nights pulled the baseline down", before.baseline < 105.0)
        assertEquals(110.0, after.baseline, 1e-6)
    }
}
