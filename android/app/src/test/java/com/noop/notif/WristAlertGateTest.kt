package com.noop.notif

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WristAlertGateTest {
    private fun post(key: String, at: Long, alertOnce: Boolean = false) =
        WristAlertGate.Post(key = key, nowMs = at, onlyAlertOnce = alertOnce)

    @Test
    fun everyNewNotificationBuzzes() {
        val gate = WristAlertGate(globalGapMs = 3_000L)
        assertTrue(gate.shouldBuzz(post("whatsapp", 0)))
        assertTrue(gate.shouldBuzz(post("gmail", 5_000L)))
        assertTrue(gate.shouldBuzz(post("instagram", 9_000L)))
    }

    @Test
    fun quickRepostsOfOneNotificationBuzzOnce() {
        val gate = WristAlertGate(sameKeyCooldownMs = 30_000L, globalGapMs = 3_000L)
        assertTrue(gate.shouldBuzz(post("chat", 0)))
        for (t in 4_000L..28_000L step 4_000L) assertFalse(gate.shouldBuzz(post("chat", t)))
        // A new message in the same chat after the cooldown buzzes again.
        assertTrue(gate.shouldBuzz(post("chat", 31_000L)))
    }

    @Test
    fun alertOnceUpdateNeverReBuzzes() {
        val gate = WristAlertGate()
        assertTrue(gate.shouldBuzz(post("dl", 0)))
        assertFalse(gate.shouldBuzz(post("dl", 10 * 60_000L, alertOnce = true)))
    }

    @Test
    fun alertOnceFirstPostStillBuzzes() {
        assertTrue(WristAlertGate().shouldBuzz(post("x", 0, alertOnce = true)))
    }

    @Test
    fun simultaneousBurstGivesOneBuzz() {
        val gate = WristAlertGate(globalGapMs = 3_000L)
        assertTrue(gate.shouldBuzz(post("a", 0)))
        assertFalse(gate.shouldBuzz(post("b", 1_000L)))
        assertTrue(gate.shouldBuzz(post("c", 3_000L)))
    }

    @Test
    fun removalLetsAReusedKeyBuzzAgain() {
        val gate = WristAlertGate(globalGapMs = 0L)
        assertTrue(gate.shouldBuzz(post("sms", 0)))
        gate.forget("sms")
        assertTrue(gate.shouldBuzz(post("sms", 1_000L)))
    }
}
