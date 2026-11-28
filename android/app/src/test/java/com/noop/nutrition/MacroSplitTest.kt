package com.noop.nutrition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MacroSplitTest {
    @Test fun usesBodyWeightForProtein() {
        val g = MacroSplit.recommend(2200.0, 85.0)
        assertEquals(136, g.protein)            // 85 kg * 1.6
        assertEquals(73, g.fat)                 // 30% of 2200 / 9
        val kcal = g.protein * 4 + g.carbs * 4 + g.fat * 9
        assertEquals(2200.0, kcal.toDouble(), 10.0)
    }

    @Test fun noWeightFallsBackToShare() {
        assertEquals(138, MacroSplit.recommend(2200.0, null).protein) // 25% of 2200 / 4
    }

    @Test fun proteinStaysInsideSaneShare() {
        val g = MacroSplit.recommend(1200.0, 120.0)  // 192 g would be 64% of calories
        assertTrue(g.protein * 4 <= 1200 * 0.35 + 1)
        assertEquals(0, MacroSplit.recommend(0.0, 80.0).protein)
    }
}
