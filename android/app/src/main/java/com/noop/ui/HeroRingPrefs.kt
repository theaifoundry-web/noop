package com.noop.ui

import android.content.Context

/**
 * Fork: which three scores sit in the Today hero, left to right. Display-only: no score is computed or
 * stored differently, this only picks which already-built score each ring shows.
 *
 * Stored as a comma-joined list of [HeroRing.raw] in the app prefs ("today.heroRings"). Decoding keeps
 * known, distinct tokens and fills any gap from [HeroRing.defaults], so it always yields exactly three.
 */
enum class HeroRing(val raw: String, val label: String, val blurb: String) {
    CHARGE("charge", "Charge", "How recovered you are today"),
    EFFORT("effort", "Effort", "Cardio load so far today"),
    SLEEP("sleep", "Sleep", "Last night's sleep score"),
    CEREBRAL("cerebral", "Cerebral", "Rolling brain blood-flow habits score"),
    FITNESS_AGE("fitnessAge", "Fitness Age", "Your Fitness Age in years"),
    NUTRITION("nutrition", "Nutrition", "7-day Nutrition Index");

    companion object {
        val defaults: List<HeroRing> = listOf(CHARGE, EFFORT, CEREBRAL)
        fun fromRaw(raw: String?): HeroRing? = entries.firstOrNull { it.raw == raw }
    }
}

object HeroRingPrefs {
    private const val KEY = "today.heroRings"

    fun rings(context: Context): List<HeroRing> = decode(NoopPrefs.of(context).getString(KEY, null))

    fun setRings(context: Context, rings: List<HeroRing>) {
        NoopPrefs.of(context).edit().putString(KEY, encode(rings)).apply()
    }

    fun encode(rings: List<HeroRing>): String = decode(rings.joinToString(",") { it.raw }).joinToString(",") { it.raw }

    /** Exactly three distinct rings: the saved ones that are known, then defaults for any gap. */
    fun decode(stored: String?): List<HeroRing> {
        val picked = stored.orEmpty().split(",").mapNotNull { HeroRing.fromRaw(it.trim()) }.distinct().take(3).toMutableList()
        for (d in HeroRing.defaults + HeroRing.entries) {
            if (picked.size >= 3) break
            if (d !in picked) picked.add(d)
        }
        return picked
    }
}
