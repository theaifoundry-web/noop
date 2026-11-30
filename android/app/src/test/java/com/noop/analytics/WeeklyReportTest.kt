package com.noop.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WeeklyReportTest {
    private val t = WeeklyReportBuilder.Targets(waterMl = 3000.0, proteinG = 120.0, kcal = 2200.0, sleepNeedHours = 8.0)
    private fun days(sleep: Double, rhr: Double, water: Double, cons: Double = 0.8) = (1..7).map {
        WeeklyReportBuilder.Day("2026-11-2$it", recovery = 60.0, sleepScore = 70.0, sleepHours = sleep, consistency = cons, windDown = 0.7,
            restingHr = rhr, hrv = 50.0, steps = 9000.0, kcal = 2000.0, proteinG = 125.0, waterMl = water)
    }

    @Test fun suggestsSleepWaterAndScale() {
        val r = WeeklyReportBuilder.build("2026-11-16", "2026-11-22", days(6.5, 58.0, 2000.0, cons = 0.4), days(7.0, 54.0, 3200.0), t,
            WeeklyReportBuilder.Body(scaleUploads = 0), 0L)
        assertTrue(r.nextWeek.any { it.contains("earlier") })
        assertTrue(r.nextWeek.any { it.contains("wake-up time") })
        assertTrue(r.nextWeek.size <= 4)
        val water = r.lines.first { it.key == "water_days" }
        assertEquals(0.0, water.value!!, 0.0); assertEquals(7.0, water.previous!!, 0.0); assertEquals(-1, water.verdict)
        assertEquals(-1, r.lines.first { it.key == "rhr" }.verdict)
    }

    @Test fun winsWhenBetter() {
        val r = WeeklyReportBuilder.build("2026-11-16", "2026-11-22", days(8.2, 52.0, 3200.0), days(7.0, 56.0, 2000.0), t,
            WeeklyReportBuilder.Body(scaleUploads = 1, weightStart = 80.0, weightEnd = 79.5), 0L)
        assertTrue(r.wins.isNotEmpty())
        assertTrue(r.nextWeek.first().startsWith("Keep the same"))
        assertTrue(r.plainText().contains("Weight (scale)"))
    }
}
