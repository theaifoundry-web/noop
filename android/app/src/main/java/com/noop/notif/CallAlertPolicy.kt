package com.noop.notif

/**
 * Small pure policy for repeated call buzzes. The controller owns Android scheduling;
 * this object keeps the cadence testable.
 *
 * A ringing call keeps buzzing until it is answered, declined or ends: [maxBuzzes] is null (no cap) by
 * default, and the controller stops the loop on the phone's OFFHOOK/IDLE broadcast or when the VoIP call
 * notification changes or goes away. Its MAX_RING_WINDOW watchdog is the backstop if that stop is lost.
 */
internal data class CallAlertPolicy(
    val repeatIntervalMs: Long = 5_000L,
    val maxBuzzes: Int? = null,
) {
    fun shouldBuzz(active: Boolean, buzzCount: Int, lastBuzzAtMs: Long?, nowMs: Long): Boolean {
        if (!active || (maxBuzzes != null && buzzCount >= maxBuzzes)) return false
        return lastBuzzAtMs == null || nowMs - lastBuzzAtMs >= repeatIntervalMs
    }

    fun nextDelayMs(buzzCount: Int): Long? =
        if (maxBuzzes == null || buzzCount < maxBuzzes) repeatIntervalMs else null
}
