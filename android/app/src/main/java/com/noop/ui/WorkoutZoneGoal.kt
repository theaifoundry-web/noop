package com.noop.ui

import android.content.Context
import com.noop.analytics.HrZoneSet
import com.noop.analytics.HrZones
import com.noop.data.HrSample

/**
 * A live-workout zone target: "spend [minutes] in Zone [zone]". Set from the live-workout screen, for
 * example 30 minutes of Zone 2, so the user can see how much of that zone is still left and adjust pace.
 */
data class ZoneGoal(val zone: Int, val minutes: Int) {
    val targetSeconds: Long get() = minutes * 60L
}

/** Where a workout stands against its [ZoneGoal]. All values in whole seconds. */
data class ZoneGoalProgress(
    val goal: ZoneGoal,
    val doneSeconds: Long,
) {
    val remainingSeconds: Long get() = (goal.targetSeconds - doneSeconds).coerceAtLeast(0L)
    val reached: Boolean get() = doneSeconds >= goal.targetSeconds
    val fraction: Float get() =
        if (goal.targetSeconds <= 0L) 1f else (doneSeconds.toFloat() / goal.targetSeconds).coerceIn(0f, 1f)
}

/** One completed pause of a live workout, wall-clock milliseconds, [startMs] inclusive to [endMs]. */
data class WorkoutPauseSpan(val startMs: Long, val endMs: Long)

/**
 * Live time in each HR zone, in WHOLE seconds, accounted against the workout clock: every second of
 * active (unpaused) time lands in exactly one bucket, so [total] always equals the TIME hero.
 *
 * - [zoneSeconds]: Zones 1..5 (zoneSeconds[0] is Zone 1).
 * - [belowZone1]: the latest reading was under Zone 1.
 * - [noReading]: no heart rate to attribute the second to, either before the first reading arrived or
 *   once the latest reading is older than [WorkoutZoneGoal.STALE_READING_MS] (strap off or disconnected).
 *   Kept apart from [belowZone1] so the screen never claims a zone it could not see.
 */
data class LiveZoneTime(
    val zoneSeconds: List<Long>,
    val belowZone1: Long,
    val noReading: Long,
) {
    val total: Long get() = zoneSeconds.sum() + belowZone1 + noReading

    /** Seconds in a zone (1..5); 0 for any other zone number. */
    fun secondsInZone(zone: Int): Long = if (zone in 1..5) zoneSeconds[zone - 1] else 0L

    companion object {
        val EMPTY = LiveZoneTime(zoneSeconds = List(5) { 0L }, belowZone1 = 0L, noReading = 0L)
    }
}

/**
 * The ONE resolver for live time-in-zone and zone-goal progress. The live-workout screen (the per-zone
 * times and the "left" countdown) and the ViewModel (the goal-reached buzz) both read through here, with
 * the same zone set, so the countdown on screen and the buzz on the wrist can never disagree about whether
 * the goal is met.
 *
 * Why this no longer reuses [HrZones.timeInZone]: that helper credits each sample with the gap to the next
 * one CAPPED at the median gap, which suits a dense 1 Hz stored stream. The live workout stream is not
 * dense. A sample is captured only when the strap's state changes, and the BLE client publishes a new heart
 * rate only when the value differs from the last one, so a steady Zone 2 effort produces a sample every few
 * seconds. Each of those multi-second gaps was credited as ~1 s, which is why 30 minutes held in Zone 2
 * showed as 12 or 13, and why the rows never added up to the workout time.
 *
 * Here the zone of the latest reading holds until the next one ("carry forward"), measured on the same
 * pause-aware clock as the TIME hero ([ActiveWorkoutClock]), then rounded so the rows sum exactly to it.
 */
object WorkoutZoneGoal {
    /** Allowed goal zones and the minute range the picker offers. */
    val zoneRange: IntRange = 1..5
    val minutesRange: IntRange = 5..240
    const val MINUTES_STEP = 5
    val default = ZoneGoal(zone = 2, minutes = 30)

    /**
     * How long one reading keeps counting toward its zone when no newer one arrives. A steady heart rate
     * legitimately goes tens of seconds without a new sample (the value has not changed), so this is
     * generous; past it the strap is most likely off the wrist or disconnected and the time is
     * [LiveZoneTime.noReading] rather than a guess.
     */
    const val STALE_READING_MS: Long = 120_000L

    /**
     * Live time in zone for an in-flight workout, accounted against its clock.
     *
     * @param samples the workout's captured HR (epoch-second ts); order does not matter.
     * @param startMs workout start, wall-clock ms.
     * @param nowMs the instant to account up to. Pass the SAME value the TIME hero uses, so the rows sum
     *   to the figure on screen.
     * @param pausedAtMs start of the open pause, or null when recording.
     * @param pausedDurationMs total of completed pauses, as the clock uses it.
     * @param pauses the completed pauses themselves. When they cover less than [pausedDurationMs] (a
     *   session restored from before pause spans were kept), the shortfall is taken from every bucket in
     *   proportion, so the rows still sum to the clock.
     */
    fun liveTimeInZone(
        samples: List<HrSample>,
        zoneSet: HrZoneSet,
        startMs: Long,
        nowMs: Long,
        pausedAtMs: Long? = null,
        pausedDurationMs: Long = 0L,
        pauses: List<WorkoutPauseSpan> = emptyList(),
    ): LiveZoneTime {
        val target = ActiveWorkoutClock.activeElapsedSeconds(
            startMs = startMs, pausedAtMs = pausedAtMs, pausedDurationMs = pausedDurationMs, nowMs = nowMs,
        )
        if (target <= 0L || nowMs <= startMs) return LiveZoneTime.EMPTY

        // Every pause, the open one included, clipped to the workout window, sorted and merged.
        val spans = (pauses + listOfNotNull(pausedAtMs?.let { WorkoutPauseSpan(it, nowMs) }))
            .map { WorkoutPauseSpan(maxOf(it.startMs, startMs), minOf(it.endMs, nowMs)) }
            .filter { it.endMs > it.startMs }
            .sortedBy { it.startMs }
        val merged = ArrayList<WorkoutPauseSpan>()
        for (p in spans) {
            val last = merged.lastOrNull()
            if (last != null && p.startMs <= last.endMs) {
                merged[merged.size - 1] = WorkoutPauseSpan(last.startMs, maxOf(last.endMs, p.endMs))
            } else merged.add(p)
        }

        // Active (unpaused) milliseconds inside [a, b).
        fun activeMs(a: Long, b: Long): Long {
            if (b <= a) return 0L
            var paused = 0L
            for (p in merged) {
                val lo = maxOf(a, p.startMs)
                val hi = minOf(b, p.endMs)
                if (hi > lo) paused += hi - lo
            }
            return (b - a - paused).coerceAtLeast(0L)
        }

        // Buckets: 0 = no reading, 1 = below Zone 1, 2..6 = Zones 1..5.
        val ms = LongArray(7)
        fun bucketOf(bpm: Int): Int {
            val z = zoneSet.zoneNumber(bpm.toDouble())
            return if (z in 1..5) z + 1 else 1
        }

        val sorted = samples.sortedBy { it.ts }
        // The reading in force at the start: the last one at or before it, if any.
        var current: HrSample? = sorted.lastOrNull { it.ts * 1000 <= startMs }
        var cursor = startMs

        // Credit [cursor, until) to [current]: its zone while fresh, "no reading" after it goes stale.
        fun creditTo(until: Long) {
            if (until <= cursor) return
            val cur = current
            if (cur == null) {
                ms[0] += activeMs(cursor, until)
            } else {
                val freshEnd = minOf(until, maxOf(cursor, cur.ts * 1000 + STALE_READING_MS))
                ms[bucketOf(cur.bpm)] += activeMs(cursor, freshEnd)
                ms[0] += activeMs(freshEnd, until)
            }
            cursor = until
        }

        for (s in sorted) {
            val t = s.ts * 1000
            if (t <= startMs) continue
            if (t >= nowMs) break
            creditTo(t)
            current = s
        }
        creditTo(nowMs)

        return reconcile(ms, target)
    }

    /**
     * Turn bucket milliseconds into whole seconds that sum EXACTLY to [target] (largest remainder), so the
     * rows can never read one second off the clock beside them. With nothing credited, all of it is
     * [LiveZoneTime.noReading].
     */
    internal fun reconcile(ms: LongArray, target: Long): LiveZoneTime {
        val totalMs = ms.sum()
        val secs = LongArray(ms.size)
        if (totalMs <= 0L) {
            secs[0] = target
        } else {
            val exact = DoubleArray(ms.size) { ms[it].toDouble() * target / totalMs }
            for (i in ms.indices) secs[i] = kotlin.math.floor(exact[i]).toLong()
            var left = target - secs.sum()
            // Hand the leftover seconds to the largest remainders; ties go to the larger bucket.
            val order = ms.indices.sortedWith(
                compareByDescending<Int> { exact[it] - secs[it] }.thenByDescending { ms[it] },
            )
            var k = 0
            while (left > 0 && k < order.size) {
                val idx = order[k]
                if (ms[idx] > 0L) { secs[idx] = secs[idx] + 1L; left-- }
                k++
                if (k == order.size && left > 0) k = 0
            }
        }
        return LiveZoneTime(
            zoneSeconds = (2..6).map { secs[it] },
            belowZone1 = secs[1],
            noReading = secs[0],
        )
    }

    fun progress(time: LiveZoneTime, goal: ZoneGoal): ZoneGoalProgress =
        ZoneGoalProgress(goal = goal, doneSeconds = time.secondsInZone(goal.zone))

    /** Clamp a picked goal into the supported range, snapping minutes to the picker's step. */
    fun sanitize(zone: Int, minutes: Int): ZoneGoal {
        val z = zone.coerceIn(zoneRange)
        val snapped = (minutes / MINUTES_STEP) * MINUTES_STEP
        return ZoneGoal(zone = z, minutes = snapped.coerceIn(minutesRange))
    }
}

/**
 * Persists the zone goal so a user who does the same Zone 2 session every day sets it once. Android-only
 * UI preference (not part of the `.noopbak` whitelist, not analytics), kept in the shared NoopPrefs file.
 */
object WorkoutZoneGoalPrefs {
    private const val KEY_ZONE = "workoutZoneGoalZone"
    private const val KEY_MINUTES = "workoutZoneGoalMinutes"

    fun load(context: Context): ZoneGoal? {
        val p = NoopPrefs.of(context)
        val zone = p.getInt(KEY_ZONE, 0)
        val minutes = p.getInt(KEY_MINUTES, 0)
        if (zone !in WorkoutZoneGoal.zoneRange || minutes <= 0) return null
        return WorkoutZoneGoal.sanitize(zone, minutes)
    }

    fun save(context: Context, goal: ZoneGoal?) {
        val e = NoopPrefs.of(context).edit()
        if (goal == null) e.remove(KEY_ZONE).remove(KEY_MINUTES)
        else e.putInt(KEY_ZONE, goal.zone).putInt(KEY_MINUTES, goal.minutes)
        e.apply()
    }
}
