package com.noop.ui

import android.content.Context
import com.noop.analytics.SleepWakeReports

/*
 * SleepWakeReportStore.kt — keeps the nights the wearer said they slept worse than shown (fork).
 *
 * The list lives in the app's preferences so it survives restarts, and is mirrored into the Context-free
 * [SleepWakeReports] that the stager reads. Loaded once at start-up (NoopApplication) and written whenever
 * the wearer changes a night on the Sleep tab. Reports older than [KEEP_DAYS] are dropped on save: a night
 * that old is outside every re-score window, so its report could never change anything again. Not part of
 * the .noopbak backup whitelist, like the HRV exclusions: it is a per-device correction.
 */
object SleepWakeReportStore {

    private const val KEY = "noop.sleepWakeReports"
    private const val KEEP_DAYS = 60L

    /** Read the saved list into [SleepWakeReports]. Safe to call more than once. */
    fun load(context: Context) {
        val saved = runCatching { NoopPrefs.of(context).getString(KEY, null) }.getOrNull()
        SleepWakeReports.set(SleepWakeReports.decode(saved))
    }

    /**
     * Replace the report for the night `[nightStart, nightEnd]` (null or empty clears it), save, and mirror.
     * Returns the night's report as saved. The caller asks for a re-score so the night is staged again.
     */
    fun put(context: Context, nightStart: Long, nightEnd: Long, report: SleepWakeReports.Report?): SleepWakeReports.Report? {
        val cutoff = System.currentTimeMillis() / 1000L - KEEP_DAYS * 86_400L
        val others = SleepWakeReports.reports.filterNot { it.nightStart < nightEnd && nightStart < it.nightEnd }
            .filter { it.nightEnd >= cutoff }
        val mine = report?.copy(
            nightStart = nightStart, nightEnd = nightEnd,
            awake = SleepWakeReports.mergeIntervals(report.awake),
        )?.takeUnless { it.isEmpty }
        val next = others + listOfNotNull(mine)
        NoopPrefs.of(context).edit().putString(KEY, SleepWakeReports.encode(next)).apply()
        SleepWakeReports.set(next, changedNight = nightStart to nightEnd)
        return mine
    }
}
