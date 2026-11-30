package com.noop.ui

import android.content.Context
import com.noop.analytics.HrZoneSet
import com.noop.analytics.HrZones
import com.noop.analytics.TimeInZone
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

/**
 * The ONE resolver for live time-in-zone and zone-goal progress. The live-workout screen (the per-zone
 * times and the "left" countdown) and the ViewModel (the goal-reached buzz) both read through here, with
 * the same zone set, so the countdown on screen and the buzz on the wrist can never disagree about whether
 * the goal is met. Time in zone is [HrZones.timeInZone], the same accounting the saved workout uses.
 */
object WorkoutZoneGoal {
    /** Allowed goal zones and the minute range the picker offers. */
    val zoneRange: IntRange = 1..5
    val minutesRange: IntRange = 5..240
    const val MINUTES_STEP = 5
    val default = ZoneGoal(zone = 2, minutes = 30)

    fun timeInZone(samples: List<HrSample>, zoneSet: HrZoneSet): TimeInZone =
        HrZones.timeInZone(samples, zoneSet)

    fun progress(time: TimeInZone, goal: ZoneGoal): ZoneGoalProgress =
        ZoneGoalProgress(goal = goal, doneSeconds = time.secondsInZone(goal.zone).toLong())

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
