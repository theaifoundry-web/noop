package com.noop.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fork: Today should not show the same number twice by default, and the tidy of saved layouts keeps the rest. */
class ForkLayoutTidyTest {
    @Test fun defaultKeyMetricsSkipTheHeroRings() {
        KeyMetric.heroDuplicates.forEach { assertFalse("$it is already a hero ring", it in KeyMetric.defaultOrder) }
        assertTrue(KeyMetric.defaultOrder.size <= METRICS_COLLAPSED_CAP)
    }

    @Test fun defaultCardsSkipWhatTodayShowsElsewhere() {
        DashboardCard.todayDuplicates.forEach { assertFalse(it in DashboardCard.defaultSelection) }
        assertTrue(DashboardCard.FITNESS_AGE in DashboardCard.defaultSelection)
    }

    @Test fun tidyKeepsTheWearersOwnChoicesInOrder() {
        val saved = listOf(KeyMetric.STEPS, KeyMetric.CHARGE, KeyMetric.HRV, KeyMetric.REST, KeyMetric.WEIGHT)
        assertEquals(listOf(KeyMetric.STEPS, KeyMetric.HRV, KeyMetric.WEIGHT), ForkLayoutTidy.tidyKeyMetrics(saved))
        assertEquals(KeyMetric.defaultOrder, ForkLayoutTidy.tidyKeyMetrics(listOf(KeyMetric.CHARGE, KeyMetric.EFFORT)))

        val cards = listOf(DashboardCard.HRV, DashboardCard.SLEEP, DashboardCard.VITALITY, DashboardCard.STRESS)
        assertEquals(listOf(DashboardCard.SLEEP, DashboardCard.STRESS), ForkLayoutTidy.tidyCards(cards))
    }
}
