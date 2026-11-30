package com.noop.analytics

/*
 * ChargeHrvExclusions.kt — nights whose HRV the wearer has left out of Charge (fork).
 *
 * A night's HRV can be plainly wrong: the strap shifted, a reading was taken by another device, or the
 * night was spent ill or drinking and the wearer does not want it to define "normal". The wearer can now
 * switch a night off from the HRV readings list. A switched-off night:
 *   - still shows its HRV, marked as left out, so nothing is hidden;
 *   - is a missing night for every Charge baseline fold (skip-and-hold, exactly like a night with no HRV);
 *   - gets no Charge of its own, because HRV is the one driver Charge cannot score without. The app then
 *     treats the day as it treats any night without HRV.
 *
 * The analytics layer is Context-free, so the set lives here and the app loads it from preferences
 * ([com.noop.ui.ChargeHrvExclusionStore]) at start-up and whenever the wearer flips a night. Every reader
 * goes through [hrvForCharge], the one place that decides, so the engine's fold, the score and the
 * dashboard's baseline cannot disagree about which nights count.
 */
object ChargeHrvExclusions {

    /** `yyyy-MM-dd` day keys whose HRV is left out of Charge. Replaced whole, never mutated in place. */
    @Volatile
    var days: Set<String> = emptySet()
        private set

    /** Replace the excluded set (the app's loader and toggle call this). */
    fun set(newDays: Set<String>) {
        days = newDays.toSet()
    }

    /** Whether [day]'s HRV is left out of Charge. */
    fun isExcluded(day: String): Boolean = day in days

    /** [value] when [day]'s HRV counts toward Charge, else null (a missing night). The ONE funnel. */
    fun hrvForCharge(day: String, value: Double?): Double? = if (day in days) null else value
}
