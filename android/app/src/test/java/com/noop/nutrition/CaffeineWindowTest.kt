package com.noop.nutrition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CaffeineWindowTest {
    private val wake = 1_000_000L            // arbitrary epoch
    private val bed = wake + 16 * 3600L       // 16 h later

    private fun plan(now: Long, intakes: List<CaffeineWindow.Intake> = emptyList(),
                     adj: CaffeineWindow.SleepAdjustment = CaffeineWindow.SleepAdjustment.NONE) =
        CaffeineWindow.plan(CaffeineWindow.Inputs(now, wake, bed, intakes, CaffeineWindow.Metabolism.TYPICAL, adj))

    @Test fun bufferThenOpenThenClosed() {
        assertEquals(CaffeineWindow.Phase.BUFFER, plan(wake + 30 * 60).phase)
        assertEquals(CaffeineWindow.Phase.OPEN, plan(wake + 3 * 3600).phase)
        assertEquals(CaffeineWindow.Phase.CLOSED, plan(bed - 3600).phase)
        assertEquals(CaffeineWindow.Phase.AFTER_BEDTIME, plan(bed + 60).phase)
        assertEquals(CaffeineWindow.Phase.BEFORE_WAKE, plan(wake - 60).phase)
    }

    @Test fun cutoffIsAtLeastNineHoursBeforeBed() {
        val p = plan(wake + 3600)
        val hoursBefore = (bed - p.cutoffEpochSec!!) / 3600.0
        // 107 mg -> 30 mg with a 5 h half-life = 5 * log2(107/30) ≈ 9.2 h, beyond the 8.8 h research floor
        assertEquals(9.17, hoursBefore, 0.05)
        assertTrue(hoursBefore >= CaffeineWindow.MIN_HOURS_BEFORE_BED)
    }

    @Test fun lateBedtimeStillCappedByWakeTime() {
        val lateBed = wake + 19 * 3600L
        val p = CaffeineWindow.plan(CaffeineWindow.Inputs(wake + 3600, wake, lateBed, emptyList()))
        assertEquals(wake + 8 * 3600L, p.cutoffEpochSec)
    }

    @Test fun drinksPullTheCutoffEarlier() {
        val base = plan(wake + 3 * 3600).cutoffEpochSec!!
        val withCoffee = plan(wake + 3 * 3600, listOf(CaffeineWindow.Intake(wake + 2 * 3600, 100.0))).cutoffEpochSec
        assertNotNull(withCoffee)
        assertTrue(withCoffee!! < base)
    }

    @Test fun afternoonCoffeeLeavesTooMuchAtBedtime() {
        // A coffee 7 h before bed (the case that "felt fine") still leaves > 30 mg at bedtime.
        val p = plan(bed - 6 * 3600, listOf(CaffeineWindow.Intake(bed - 7 * 3600, 107.0)))
        assertTrue(p.mgAtBedtime > CaffeineWindow.SLEEP_SAFE_MG)
    }

    @Test fun tooMuchCaffeineClosesTheWindow() {
        val p = plan(wake + 9 * 3600, listOf(CaffeineWindow.Intake(wake + 8 * 3600, 400.0)))
        assertNull(p.cutoffEpochSec)
        assertEquals(CaffeineWindow.Phase.CLOSED, p.phase)
        assertTrue(p.windowEmpty)
        assertNotNull(p.safeAgainEpochSec)
    }

    @Test fun poorSleepPullsCutoffEarlierBonusPushesLater() {
        val now = wake + 3600
        val normal = plan(now).cutoffEpochSec!!
        assertEquals(normal - 3600, plan(now, adj = CaffeineWindow.SleepAdjustment.EARLY).cutoffEpochSec)
        assertEquals(normal + 900, plan(now, adj = CaffeineWindow.SleepAdjustment.BONUS).cutoffEpochSec)
        // A bonus never crosses the 8.8 h research floor.
        assertTrue(bed - plan(now, adj = CaffeineWindow.SleepAdjustment.BONUS).cutoffEpochSec!! >= (8.8 * 3600).toLong())
    }

    @Test fun unknownDoseCountsAsStandard() {
        val p = plan(wake + 3 * 3600, listOf(CaffeineWindow.Intake(wake + 2 * 3600, null)))
        assertEquals(1, p.assumedDoseCount)
        assertTrue(p.mgNow > 80)
    }

    @Test fun futureIntakeIgnored() {
        val p = plan(wake + 3 * 3600, listOf(CaffeineWindow.Intake(wake + 6 * 3600, 200.0)))
        assertEquals(0.0, p.mgNow, 1e-9)
    }

    @Test fun typicalBedtimeHandlesMidnight() {
        assertEquals(24 * 60, CaffeineWindow.typicalBedMinute(listOf(23 * 60 + 30, 30)))
        assertNull(CaffeineWindow.typicalBedMinute(emptyList()))
    }

    @Test fun sleepAdjustments() {
        assertEquals(CaffeineWindow.SleepAdjustment.UNKNOWN, CaffeineWindow.adjustmentFor(null, null, null))
        assertEquals(CaffeineWindow.SleepAdjustment.GO_EASY, CaffeineWindow.adjustmentFor(4.5, 90.0, 80.0))
        assertEquals(CaffeineWindow.SleepAdjustment.EARLY, CaffeineWindow.adjustmentFor(5.5, 90.0, 80.0))
        assertEquals(CaffeineWindow.SleepAdjustment.BONUS, CaffeineWindow.adjustmentFor(8.0, 0.92, 75.0))
        assertEquals(CaffeineWindow.SleepAdjustment.NONE, CaffeineWindow.adjustmentFor(7.0, 85.0, 50.0))
    }
}
