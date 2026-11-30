package com.noop.ui

import android.content.Context
import com.noop.analytics.ChargeHrvExclusions

/*
 * ChargeHrvExclusionStore.kt — keeps the nights whose HRV the wearer left out of Charge (fork).
 *
 * The set lives in the app's preferences so it survives restarts, and is mirrored into the Context-free
 * [ChargeHrvExclusions] that the analytics engine reads. Loaded once at start-up (NoopApplication) and
 * written whenever the wearer flips a night in the HRV readings list. Not part of the .noopbak backup
 * whitelist: it is a per-device choice about which nights to trust, like the recalibration epochs.
 */
object ChargeHrvExclusionStore {

    private const val KEY = "noop.chargeExcludedHrvDays"

    /** Read the saved set into [ChargeHrvExclusions]. Safe to call more than once. */
    fun load(context: Context) {
        val saved = runCatching { NoopPrefs.of(context).getStringSet(KEY, emptySet()) }.getOrNull()
        ChargeHrvExclusions.set(saved?.toSet() ?: emptySet())
    }

    /**
     * Leave [day]'s HRV out of Charge ([excluded] true) or put it back (false), save, and mirror the new set.
     * Returns the new set. The caller asks for a re-score so Charge and its baseline pick up the change.
     */
    fun setExcluded(context: Context, day: String, excluded: Boolean): Set<String> {
        val next = ChargeHrvExclusions.days.toMutableSet().apply { if (excluded) add(day) else remove(day) }
        NoopPrefs.of(context).edit().putStringSet(KEY, next).apply()
        ChargeHrvExclusions.set(next)
        return next
    }
}
