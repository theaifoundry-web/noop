package com.noop.cerebral

import com.noop.analytics.SedentaryDetector
import com.noop.analytics.WorkoutDetector
import com.noop.data.GravitySample

/**
 * Fork: automatic desk resets for the Cerebral tab (Android only, no Swift twin, nothing stored in the
 * `.noopbak` whitelist). Pure: every input is passed in, so it is unit-tested without a strap.
 *
 * From the band's wrist motion (the same gravity signal and thresholds the shipped inactivity reminder,
 * [SedentaryDetector], uses: desk work stays under [moveThresholdG], walking goes over it):
 *  - BUZZ: once per sitting stretch, when the wearer has been sitting for [Config.sitMinutes] and is still
 *    sitting. Never in the first [Config.quietAfterWakeMin] minutes after waking, never in the last
 *    [Config.quietBeforeBedMin] minutes before their usual bedtime, never when the band is off the wrist.
 *  - COUNT: a desk reset is a walk of at least [Config.walkMinutes] that ends a sitting stretch of at least
 *    [Config.minSitBeforeResetMin], inside the waking day. Each walk is counted once ([State.lastCountedWalkStart]).
 *
 * The band only hands motion over when it syncs (every 7 to 15 minutes), so the buzz and the count both
 * land up to that long after the fact. That is a limit of the WHOOP 4.0, not something this can fix.
 */
object DeskResetEngine {

    data class Config(
        val sitMinutes: Int = 45,
        val walkMinutes: Int = 2,
        val minSitBeforeResetMin: Int = 30,
        val quietAfterWakeMin: Int = 60,
        val quietBeforeBedMin: Int = 60,
        val moveThresholdG: Double = SedentaryDetector.DEFAULT_MOVE_THRESHOLD_G,
        val smoothWindowS: Double = 120.0,
        /** Newest motion older than this is not "now": no buzz from stale data. */
        val freshS: Long = 30 * 60L,
    )

    data class State(val lastBuzzAt: Long = 0L, val lastCountedWalkStart: Long = 0L)

    /** A run of sitting or moving, in unix seconds. */
    data class Segment(val start: Long, val end: Long, val moving: Boolean) {
        val durationS: Long get() = end - start
    }

    data class Decision(
        val buzz: Boolean,
        /** Start times of walks to count as desk resets (each one is +1). */
        val resets: List<Long>,
        val next: State,
        /** How long the current sitting stretch is, in minutes (for the log). */
        val sittingMin: Int? = null,
    )

    /** Split motion into sitting and moving runs. A gap in the data longer than 20 min starts a new run. */
    fun segments(gravity: List<GravitySample>, cfg: Config = Config()): List<Segment> {
        val rows = gravity.sortedBy { it.ts }
        if (rows.size < 2) return emptyList()
        val motion = WorkoutDetector.activitySeries(rows)
        val smoothed = WorkoutDetector.smoothedIntensity(motion, cfg.smoothWindowS)
        val out = ArrayList<Segment>()
        var start = motion[0].ts
        var moving = smoothed[0] > cfg.moveThresholdG
        var last = motion[0].ts
        for (i in 1 until motion.size) {
            val t = motion[i].ts
            val m = smoothed[i] > cfg.moveThresholdG
            if (t - last > SedentaryDetector.MAX_GAP_S) {
                out += Segment(start, last, moving); start = t; moving = m
            } else if (m != moving) {
                out += Segment(start, t, moving); start = t; moving = m
            }
            last = t
        }
        out += Segment(start, last, moving)
        return out.filter { it.durationS > 0 }
    }

    /**
     * Whether [ts] is inside the waking window that allows a buzz: at least [Config.quietAfterWakeMin] after
     * [wakeTs] and at least [Config.quietBeforeBedMin] before [bedTs] (the coming bedtime).
     */
    fun buzzWindowOpen(ts: Long, wakeTs: Long, bedTs: Long, cfg: Config = Config()): Boolean =
        ts >= wakeTs + cfg.quietAfterWakeMin * 60L && ts <= bedTs - cfg.quietBeforeBedMin * 60L

    /**
     * [wakeTs]: when the wearer last woke (end of last night's sleep). [bedTs]: their usual bedtime tonight.
     * [worn]: whether the band is on the wrist now.
     */
    fun evaluate(
        gravity: List<GravitySample>,
        nowSec: Long,
        wakeTs: Long,
        bedTs: Long,
        worn: Boolean,
        state: State,
        cfg: Config = Config(),
    ): Decision {
        val segs = segments(gravity, cfg)
        if (segs.isEmpty()) return Decision(false, emptyList(), state)

        // Count walks that end a long enough sitting stretch, inside the waking day, once each.
        val resets = ArrayList<Long>()
        var lastCounted = state.lastCountedWalkStart
        for (i in 1 until segs.size) {
            val walk = segs[i]; val sit = segs[i - 1]
            if (!walk.moving || sit.moving) continue
            if (walk.start <= lastCounted) continue
            if (sit.end != walk.start) continue // a data gap between them: we can't say they stood up from sitting
            if (walk.durationS < cfg.walkMinutes * 60L) continue
            if (sit.durationS < cfg.minSitBeforeResetMin * 60L) continue
            if (walk.start < wakeTs || walk.start > bedTs) continue
            resets += walk.start
            lastCounted = walk.start
        }

        // Buzz once when the current stretch of sitting passes the threshold.
        val cur = segs.last()
        val fresh = nowSec - cur.end <= cfg.freshS
        val sittingMin = if (!cur.moving) (cur.durationS / 60).toInt() else null
        val buzz = worn && fresh && !cur.moving &&
            cur.durationS >= cfg.sitMinutes * 60L &&
            state.lastBuzzAt < cur.start &&
            buzzWindowOpen(cur.end, wakeTs, bedTs, cfg)
        return Decision(
            buzz = buzz,
            resets = resets,
            next = State(lastBuzzAt = if (buzz) nowSec else state.lastBuzzAt, lastCountedWalkStart = lastCounted),
            sittingMin = sittingMin,
        )
    }

    /** Median of minute-of-day values that may wrap midnight (bedtimes such as 23:30 and 00:15). */
    fun usualBedtimeMinute(onsetMinutes: List<Int>): Int? {
        if (onsetMinutes.isEmpty()) return null
        // Shift so the evening and the small hours sort together: noon becomes 0.
        val shifted = onsetMinutes.map { Math.floorMod(it - 12 * 60, 1440) }.sorted()
        val n = shifted.size
        val med = if (n % 2 == 1) shifted[n / 2] else (shifted[n / 2 - 1] + shifted[n / 2]) / 2
        return Math.floorMod(med + 12 * 60, 1440)
    }
}
