package com.noop.ui

import android.content.Context

/**
 * Fork: a one-time tidy of the Today layout so the same number is not shown three times on one screen.
 *
 * Before this, a default Today showed HRV and resting HR in Key Metrics, again in the Recovery Vitals rows
 * and again in Your Cards, and Charge / Effort / Sleep in the hero rings and again as Key Metric tiles
 * (labelled Recovery / Strain). The defaults are fixed in [KeyMetric.defaultOrder] and
 * [DashboardCard.defaultSelection]; this applies the same tidy to layouts that were already saved, once.
 * Everything it removes stays available in the editors, so a wearer can add any of it back.
 */
internal object ForkLayoutTidy {
    private const val KEY_DONE = "fork.todayTidy.v1"

    fun runOnce(context: Context) {
        val prefs = NoopPrefs.of(context)
        if (prefs.getBoolean(KEY_DONE, false)) return
        runCatching {
            // Key Metrics: drop the hero duplicates from a saved layout (an unsaved one already uses the new default).
            val savedMetrics = prefs.getString("today.keyMetrics", null)
            if (!savedMetrics.isNullOrBlank()) {
                val kept = tidyKeyMetrics(KeyMetricPrefs.decodeEnabled(savedMetrics))
                KeyMetricPrefs.setEnabled(context, kept)
            }
            // Your cards: drop the cards that repeat Key Metrics / the Fitness Age panel.
            val savedCards = prefs.getString("today.dashboardCards", null)
            if (!savedCards.isNullOrBlank()) {
                val kept = tidyCards(DashboardCardPrefs.decodeEnabled(savedCards))
                DashboardCardPrefs.setEnabled(context, kept)
            }
            // Recovery Vitals (HRV / resting HR / respiratory rows) repeats Key Metrics: hide it, reversibly.
            val hidden = TodayLayoutPrefs.hidden(context)
            if (TodaySection.RECOVERY_VITALS !in hidden) {
                TodayLayoutPrefs.setHidden(context, hidden + TodaySection.RECOVERY_VITALS)
            }
        }
        prefs.edit().putBoolean(KEY_DONE, true).apply()
    }

    /** Pure: a saved Key Metrics layout without the hero duplicates (falls back to the default if that empties it). */
    fun tidyKeyMetrics(saved: List<KeyMetric>): List<KeyMetric> =
        saved.filterNot { it in KeyMetric.heroDuplicates }.ifEmpty { KeyMetric.defaultOrder }

    /** Pure: a saved Your-cards selection without the cards Today already shows elsewhere. */
    fun tidyCards(saved: List<DashboardCard>): List<DashboardCard> =
        saved.filterNot { it in DashboardCard.todayDuplicates }.ifEmpty { DashboardCard.defaultSelection }
}
