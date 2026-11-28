package com.noop.notif

/**
 * Decides whether ONE posted notification may buzz the strap (wrist alerts for every notification).
 *
 * `onNotificationPosted` fires on every post AND every update of a notification. Messaging and mail apps
 * re-post the same notification key for silent refreshes (download finished, "checking for messages",
 * read on another device) and sometimes as a repeating unread nag. On a WHOOP 4.0 every buzz is preset 2,
 * the graduated ALARM pattern, so buzzing on each re-post felt like long vibrations with pauses that only
 * stopped once the phone was picked up.
 *
 * Every new notification buzzes once. The rules that fold updates and bursts into that one buzz:
 *  1. A key we already buzzed for, re-posted with FLAG_ONLY_ALERT_ONCE: Android itself treats it as a
 *     silent update, so we do too.
 *  2. A key we already buzzed for, re-posted inside [sameKeyCooldownMs]: an update, not a new alert.
 *     After the cooldown a re-post (for example a new message in the same chat) buzzes again.
 *  3. Any buzz inside [globalGapMs] of the previous one: several notifications landing together (a
 *     group and its children, two apps at once) give one buzz instead of queueing patterns back to back.
 *
 * A key is forgotten when its notification is removed, so a genuinely new notification that reuses an
 * id buzzes again. Pure and Android-free so the cadence is unit-tested (twin of [CallAlertPolicy]).
 */
internal class WristAlertGate(
    val sameKeyCooldownMs: Long = 30_000L,
    val globalGapMs: Long = 3_000L,
    private val maxTrackedKeys: Int = 256,
) {
    data class Post(
        val key: String,
        val nowMs: Long,
        /** Android's alert-once flag (Notification.FLAG_ONLY_ALERT_ONCE). */
        val onlyAlertOnce: Boolean,
    )

    private val lastBuzzByKey = LinkedHashMap<String, Long>()
    private var lastBuzzAtMs: Long? = null

    /** Returns true when the strap should buzz, and records the buzz. */
    @Synchronized
    fun shouldBuzz(post: Post): Boolean {
        val prevForKey = lastBuzzByKey[post.key]
        if (prevForKey != null) {
            if (post.onlyAlertOnce) return false
            if (post.nowMs - prevForKey < sameKeyCooldownMs) return false
        }
        val prevAny = lastBuzzAtMs
        if (prevAny != null && post.nowMs - prevAny in 0 until globalGapMs) return false

        lastBuzzByKey.remove(post.key)
        lastBuzzByKey[post.key] = post.nowMs
        while (lastBuzzByKey.size > maxTrackedKeys) {
            lastBuzzByKey.remove(lastBuzzByKey.keys.first())
        }
        lastBuzzAtMs = post.nowMs
        return true
    }

    @Synchronized
    fun forget(key: String) {
        lastBuzzByKey.remove(key)
    }
}
