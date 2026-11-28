package com.noop.nutrition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LightWindowTest {
    // 2026-11-28 00:00 in Dubai (UTC+4) = 2026-11-27T20:00Z
    private val dayStart = 1795896000L - 86400L
    private val lat = 25.2; private val lon = 55.27

    @Test fun dubaiSunTimesAndUv() {
        val (rise, set) = LightWindow.sunTimes(dayStart, lat, lon)
        assertNotNull(rise); assertNotNull(set)
        val riseLocalMin = ((rise!! - dayStart) / 60).toInt()
        val setLocalMin = ((set!! - dayStart) / 60).toInt()
        assertTrue("sunrise $riseLocalMin", riseLocalMin in (6 * 60 + 35)..(7 * 60 + 5))
        assertTrue("sunset $setLocalMin", setLocalMin in (17 * 60 + 15)..(17 * 60 + 45))
        val hours = LightWindow.estimatedHours(dayStart, lat, lon)
        val peak = hours.maxOf { it.uv }
        assertTrue("peak $peak", peak in 4.0..7.0)
    }

    @Test fun planMorningEndsWhenUvReachesThree() {
        val hours = (0 until 24).map { h -> LightWindow.Hour(dayStart + h * 3600L, when (h) { in 0..6 -> 0.0; 7 -> 0.5; 8 -> 1.5; 9 -> 3.2; 10 -> 5.0; 11 -> 7.0; 12 -> 8.5; 13 -> 8.0; 14 -> 6.0; 15 -> 4.0; 16 -> 2.0; else -> 0.0 }) }
        val wake = dayStart + 7 * 3600L + 1800
        val p = LightWindow.plan(hours, dayStart + 6 * 3600 + 50 * 60, dayStart + 17 * 3600 + 30 * 60, wake, dayStart + 23 * 3600L, estimated = false)
        assertEquals(wake, p.morningStart)
        assertEquals(dayStart + 9 * 3600L, p.morningEnd)
        assertEquals(dayStart + 9 * 3600L, p.vitaminDStart)
        assertEquals(dayStart + 11 * 3600L, p.vitaminDEnd)
        assertEquals(dayStart + 12 * 3600L, p.strongStart)
        assertEquals(dayStart + 14 * 3600L, p.strongEnd)
        assertEquals(8.5, p.peakUv, 1e-9)
        assertEquals("Very high", LightWindow.category(8.5))
    }
}
