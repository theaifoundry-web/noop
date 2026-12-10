package com.noop.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class HeroRingPrefsTest {
    @Test fun defaultsWhenUnset() {
        assertEquals(HeroRing.defaults, HeroRingPrefs.decode(null))
    }

    @Test fun keepsAValidChoice() {
        assertEquals(listOf(HeroRing.SLEEP, HeroRing.FITNESS_AGE, HeroRing.NUTRITION), HeroRingPrefs.decode("sleep,fitnessAge,nutrition"))
    }

    @Test fun dropsUnknownAndDuplicateTokensAndFills() {
        assertEquals(listOf(HeroRing.NUTRITION, HeroRing.CHARGE, HeroRing.EFFORT), HeroRingPrefs.decode("nutrition,bogus,nutrition"))
    }
}
