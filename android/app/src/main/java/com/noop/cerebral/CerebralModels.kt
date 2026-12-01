package com.noop.cerebral

/** When in the day a checklist item belongs. */
enum class HabitGroup(val label: String) { MORNING("Morning"), DAYTIME("Daytime"), EVENING("Evening"), NIGHT("Night") }

/**
 * How a checklist item gets ticked.
 *  - [MANUAL]: the user (or the coach) ticks it.
 *  - [COUNTER]: tapped up to [CerebralHabit.target] times a day (desk resets).
 *  - [AUTO_*]: filled in from the band or another tab, never typed into Cerebral.
 */
enum class HabitKind { MANUAL, COUNTER, AUTO_WATER, AUTO_ZONE2, AUTO_PROTEIN, AUTO_SLEEP, AUTO_STANDUP }

/**
 * One daily checklist item. [weight] is 3 (high), 2 (medium) or 1 (low). [id] is stable: it is the key in
 * storage and what the coach passes to tick it.
 */
data class CerebralHabit(
    val id: String,
    val label: String,
    val group: HabitGroup,
    val weight: Int,
    val kind: HabitKind = HabitKind.MANUAL,
    val hint: String? = null,
    val target: Int = 1,
    val custom: Boolean = false,
) {
    val isAuto: Boolean get() = kind.name.startsWith("AUTO_")

    companion object {
        /** The built-in routine, from the user's plan. Custom items are added on top of these. */
        val BUILT_IN: List<CerebralHabit> = listOf(
            CerebralHabit("slow_wake", "Slow wake-up", HabitGroup.MORNING, 1,
                hint = "Sit on the edge of the bed for 30 sec, 10 ankle pumps, then stand"),
            CerebralHabit("electrolytes", "500 ml electrolytes", HabitGroup.MORNING, 3,
                hint = "Within 15 min of waking. Log the 500 ml as water too"),
            CerebralHabit("breathing", "15 min slow breathing", HabitGroup.MORNING, 2,
                hint = "4 sec in, 6 sec out through the nose. No breath-holding, no rapid breathing"),
            CerebralHabit("standup_check", "Morning stand-up check", HabitGroup.MORNING, 2, HabitKind.AUTO_STANDUP,
                hint = "Ticks itself when you finish the check below"),
            CerebralHabit("water", "Water target", HabitGroup.DAYTIME, 3, HabitKind.AUTO_WATER,
                hint = "From Nutrition. Sip steadily, don't chug a litre at once"),
            CerebralHabit("desk_resets", "Desk resets", HabitGroup.DAYTIME, 2, HabitKind.COUNTER,
                hint = "Stand slowly, 10 calf raises, walk 2 min. The band buzzes once after a long sit and counts the walk; tap + for any it missed", target = 8),
            CerebralHabit("zone2", "Zone 2 cardio, 30 min", HabitGroup.DAYTIME, 3, HabitKind.AUTO_ZONE2,
                hint = "From your recorded workouts. Cool down 5 min before stopping"),
            CerebralHabit("protein", "Protein target", HabitGroup.DAYTIME, 2, HabitKind.AUTO_PROTEIN,
                hint = "From Nutrition when meals are logged, otherwise tick it"),
            CerebralHabit("zinc_foods", "Zinc and magnesium foods", HabitGroup.DAYTIME, 1,
                hint = "Pumpkin seeds, sesame, almonds, spinach, eggs"),
            CerebralHabit("screens_off", "Screens off 45 min before bed", HabitGroup.EVENING, 1),
            CerebralHabit("neck_release", "3 min neck release", HabitGroup.EVENING, 2,
                hint = "Gentle chin tucks and side stretches"),
            CerebralHabit("sleep", "Sleep 7.5 to 8 h", HabitGroup.NIGHT, 3, HabitKind.AUTO_SLEEP,
                hint = "From the band"),
        )
    }
}

/** A symptom type with a one-tap chip. [OTHER] carries its own name in [CerebralSymptom.customName]. */
enum class SymptomType(val key: String, val label: String) {
    DIZZY_STANDING("dizzy_standing", "Dizzy on standing"),
    DIZZY_WALKING("dizzy_walking", "Dizzy when walking"),
    EAR_RINGING("ear_ringing", "Ear ringing"),
    HEAD_HEAVINESS("head_heaviness", "Head heaviness"),
    TWITCHING("twitching", "Twitching"),
    HEADACHE("headache", "Headache"),
    OTHER("other", "Other");

    companion object {
        fun fromKey(k: String?): SymptomType? {
            val s = k?.trim()?.lowercase()?.replace(' ', '_')?.replace('-', '_') ?: return null
            return entries.firstOrNull { it.key == s || it.label.lowercase().replace(' ', '_') == s }
        }
    }
}

/** What set a symptom off, optional. */
enum class SymptomTrigger(val key: String, val label: String) {
    ESCALATOR("escalator", "Escalator"),
    ELEVATOR("elevator", "Elevator"),
    DRIVING("driving", "Driving"),
    AFTER_SITTING("after_sitting", "After sitting"),
    AFTER_EXERCISE("after_exercise", "After exercise"),
    OTHER("other", "Other");

    companion object {
        fun fromKey(k: String?): SymptomTrigger? {
            val s = k?.trim()?.lowercase()?.replace(' ', '_')?.replace('-', '_')?.takeIf { it.isNotEmpty() } ?: return null
            return entries.firstOrNull { it.key == s || it.label.lowercase().replace(' ', '_') == s } ?: OTHER
        }
    }
}

/**
 * One logged symptom. [ts] is unix seconds, [day] its local day (yyyy-MM-dd). [hrBpm] is the band's average
 * heart rate in the 5 minutes either side, captured when it is logged (null when the band had no reading).
 */
data class CerebralSymptom(
    val id: String,
    val ts: Long,
    val day: String,
    val type: SymptomType,
    val severity: Int,
    val trigger: SymptomTrigger? = null,
    val note: String? = null,
    val customName: String? = null,
    val hrBpm: Double? = null,
) {
    val name: String get() = if (type == SymptomType.OTHER) customName?.takeIf { it.isNotBlank() } ?: "Other" else type.label
}
