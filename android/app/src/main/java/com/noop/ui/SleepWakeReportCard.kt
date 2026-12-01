package com.noop.ui

import com.noop.R
import android.app.TimePickerDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.noop.analytics.SleepWakeReports
import java.util.Calendar

/*
 * SleepWakeReportCard.kt — "Slept worse than this?" under the Sleep tab's stage breakdown (fork).
 *
 * Lets the wearer tell NOOP what the band cannot see: that they slept badly (the night is re-staged in
 * wake-sensitive mode) and, when they remember, when they were awake (those minutes are staged awake).
 * See [SleepWakeReports] for what each does. The card only collects the report; [onSave] persists it and
 * re-scores, so the stage split, efficiency, sleep score and Charge all update together.
 */
@Composable
internal fun SleepWakeReportCard(
    nightStart: Long,
    nightEnd: Long,
    // Persist + re-score; call the second argument when the re-score is done.
    onSave: (SleepWakeReports.Report?, () -> Unit) -> Unit,
) {
    if (nightEnd <= nightStart) return
    val context = LocalContext.current
    val is24h = ClockPrefs.uses24Hour(context)
    var report by remember(nightStart, nightEnd) {
        mutableStateOf(SleepWakeReports.forNight(nightStart, nightEnd))
    }
    var saving by remember(nightStart, nightEnd) { mutableStateOf(false) }
    fun save(next: SleepWakeReports.Report?) {
        val cleaned = next?.takeUnless { it.isEmpty }
        report = cleaned
        saving = true
        onSave(cleaned) { saving = false }
    }
    val current = report ?: SleepWakeReports.Report(nightStart, nightEnd, rough = false, awake = emptyList())

    NoopCard(tint = Palette.restColor) {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space12)) {
            Text(uiString(R.string.swr_title), style = NoopType.subhead, color = Palette.textPrimary)
            Text(uiString(R.string.swr_hint), style = NoopType.footnote, color = Palette.textTertiary)
            SettingsToggleRow(
                title = uiString(R.string.swr_rough_title),
                detail = uiString(R.string.swr_rough_detail),
                checked = current.rough,
                onCheckedChange = { on -> save(current.copy(rough = on)) },
            )
            for (stretch in current.awake) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        uiString(
                            R.string.swr_awake_row,
                            clockTimeLabel(stretch.first, is24h),
                            clockTimeLabel(stretch.second, is24h),
                        ),
                        style = NoopType.subhead,
                        color = Palette.textPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { save(current.copy(awake = current.awake - stretch)) }) {
                        Text(uiString(R.string.swr_remove), style = NoopType.footnote, color = Palette.accent)
                    }
                }
            }
            AwakeStretchPicker(nightStart, nightEnd) { stretch ->
                save(current.copy(awake = SleepWakeReports.mergeIntervals(current.awake + stretch)))
            }
            if (saving) {
                Text(uiString(R.string.swr_saving), style = NoopType.caption, color = Palette.textTertiary)
            }
        }
    }
}

/** "Add awake time": two clock pickers (from, until), each mapped onto this night by [nightClockTs]. */
@Composable
private fun AwakeStretchPicker(nightStart: Long, nightEnd: Long, onPicked: (Pair<Long, Long>) -> Unit) {
    val context = LocalContext.current
    var step by remember { mutableStateOf(0) }  // 0 idle, 1 picking "from", 2 picking "until"
    var fromTs by remember { mutableLongStateOf(0L) }
    NoopButton(
        text = uiString(R.string.swr_add_awake),
        leadingIcon = Icons.Filled.Add,
        kind = NoopButtonKind.Secondary,
        onClick = { step = 1 },
    )
    if (step == 1) {
        val seed = Calendar.getInstance().apply { timeInMillis = ((nightStart + nightEnd) / 2) * 1000L }
        DisposableEffect(Unit) {
            val dialog = TimePickerDialog(
                context,
                { _, h, m ->
                    fromTs = nightClockTs(nightStart, nightEnd, nightStart, h, m)
                    step = 2
                },
                seed.get(Calendar.HOUR_OF_DAY), seed.get(Calendar.MINUTE), true,
            ).apply { setTitle(uiString(R.string.swr_awake_from)) }
            dialog.setOnDismissListener { if (step == 1) step = 0 }
            dialog.show()
            onDispose { runCatching { dialog.dismiss() } }
        }
    }
    if (step == 2) {
        val seed = Calendar.getInstance().apply { timeInMillis = (fromTs + 30 * 60L) * 1000L }
        DisposableEffect(Unit) {
            val dialog = TimePickerDialog(
                context,
                { _, h, m ->
                    val until = nightClockTs(nightStart, nightEnd, fromTs + 60L, h, m)
                    if (until > fromTs + 60L) onPicked(fromTs to until)
                    step = 0
                },
                seed.get(Calendar.HOUR_OF_DAY), seed.get(Calendar.MINUTE), true,
            ).apply { setTitle(uiString(R.string.swr_awake_until)) }
            dialog.setOnDismissListener { if (step == 2) step = 0 }
            dialog.show()
            onDispose { runCatching { dialog.dismiss() } }
        }
    }
}

/**
 * The first instant at or after [notBefore] whose local clock reads [hour]:[minute], clamped into the night
 * `[nightStart, nightEnd]`. A night crosses midnight, so "02:30" picked for a night that began at 23:30
 * lands on the next morning, never on the evening before. A time up to two hours before [notBefore] snaps
 * to [notBefore] instead of jumping a day.
 */
internal fun nightClockTs(nightStart: Long, nightEnd: Long, notBefore: Long, hour: Int, minute: Int): Long {
    val cal = Calendar.getInstance().apply {
        timeInMillis = notBefore * 1000L
        set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, minute)
        set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }
    var ts = cal.timeInMillis / 1000L
    // Earlier than allowed: a few minutes early (a "from" picked just before the detected bedtime) means
    // the start of the window; further back means the same clock time on the next day.
    if (ts < notBefore) ts = if (notBefore - ts <= 2 * 3_600L) notBefore else {
        cal.add(Calendar.DAY_OF_MONTH, 1); cal.timeInMillis / 1000L
    }
    return ts.coerceIn(nightStart, nightEnd)
}
