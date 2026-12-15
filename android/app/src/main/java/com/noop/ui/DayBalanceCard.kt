package com.noop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.noop.analytics.DayBalance
import com.noop.analytics.DayBalanceEngine
import com.noop.analytics.SleepSpan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

/**
 * Fork: reads one calendar day's motion and sleep and splits it with [DayBalanceEngine]. Today runs from
 * midnight to now. Null when the day has not started or the read fails.
 */
internal suspend fun loadDayBalance(vm: AppViewModel, day: LocalDate, nowSec: Long): DayBalance? =
    withContext(Dispatchers.IO) {
        runCatching {
            val zone = ZoneId.systemDefault()
            val from = day.atStartOfDay(zone).toEpochSecond()
            val to = minOf(day.plusDays(1).atStartOfDay(zone).toEpochSecond(), nowSec)
            if (to <= from) return@runCatching null
            val strap = vm.activeStrapId
            val gravity = vm.repo.gravitySamplesUnion(strap, from, to, limit = 200_000)
            // A night that started the evening before still covers this morning, so read back a day.
            val sleep = vm.repo.sleepSessionsMerged(strap, from - 86_400, to)
                .map { SleepSpan(it.effectiveStartTs, it.endTs) }
            DayBalanceEngine.compute(gravity, sleep, from, to)
        }.getOrNull()
    }

/** "2h 05m" / "45m". */
internal fun dayBalanceHm(seconds: Long): String {
    val m = (seconds / 60.0).roundToInt()
    return if (m >= 60) "${m / 60}h ${"%02d".format(m % 60)}m" else "${m}m"
}

/**
 * Fork: the day as Asleep / Still / Moving. Still is labelled as what it is (sitting, standing still or
 * lying awake), because a wrist cannot honestly tell those apart. When the band sent too little motion the
 * card says so instead of showing a split.
 */
@Composable
internal fun DayBalanceCard(vm: AppViewModel, day: LocalDate, isToday: Boolean) {
    var balance by remember(day) { mutableStateOf<DayBalance?>(null) }
    var loaded by remember(day) { mutableStateOf(false) }
    LaunchedEffect(day, isToday) {
        while (true) {
            balance = loadDayBalance(vm, day, System.currentTimeMillis() / 1000)
            loaded = true
            if (!isToday) break
            delay(10 * 60_000L)   // motion arrives in ~15 min offloads; no point re-reading faster
        }
    }

    val sleepColor = Palette.sleepDeep
    val stillColor = Palette.metricAmber
    val movingColor = Palette.statusPositive
    val gapColor = Palette.hairline

    NoopCard(padding = 18.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Overline(if (isToday) "Your day so far" else "Your day", modifier = Modifier.weight(1f))
                Text("Asleep · Still · Moving", style = NoopType.footnote, color = Palette.textTertiary)
            }
            val b = balance
            when {
                !loaded -> Text("Reading your band's motion…", style = NoopType.subhead, color = Palette.textSecondary)
                b == null || b.awakeS < DayBalanceEngine.MIN_AWAKE_S ->
                    Text("Nothing to show yet for this day.", style = NoopType.subhead, color = Palette.textSecondary)
                !b.enoughData -> {
                    Text(
                        "Not enough motion data from your band to split this day honestly. It measured " +
                            "${(b.coverage * 100).roundToInt()}% of your awake time; at least " +
                            "${(DayBalanceEngine.MIN_COVERAGE * 100).roundToInt()}% is needed. Keeping the band " +
                            "on and syncing through the day fixes this.",
                        style = NoopType.subhead, color = Palette.textSecondary,
                    )
                    if (b.sleepS > 0) BalanceRow("Asleep", b.sleepS, sleepColor, null)
                }
                else -> {
                    SegmentBar(
                        segments = listOf(
                            sleepColor to b.sleepS.toFloat(),
                            stillColor to b.stillS.toFloat(),
                            movingColor to b.movingS.toFloat(),
                            gapColor to b.unmeasuredS.toFloat(),
                        ),
                        modifier = Modifier.fillMaxWidth(),
                        height = 18.dp,
                    )
                    BalanceRow("Asleep", b.sleepS, sleepColor, null)
                    BalanceRow(
                        "Still", b.stillS, stillColor,
                        "${(b.stillShare * 100).roundToInt()}% of measured awake time",
                    )
                    BalanceRow("Moving", b.movingS, movingColor, null)
                    if (b.unmeasuredS >= 60) BalanceRow("Not measured", b.unmeasuredS, gapColor, null)
                    if (b.longestStillS >= 5 * 60) {
                        Text(
                            buildString {
                                append("Longest still stretch ${dayBalanceHm(b.longestStillS)}")
                                if (b.longStillStretches > 0) {
                                    append(" · ${b.longStillStretches} stretch")
                                    if (b.longStillStretches > 1) append("es")
                                    append(" over 30 min")
                                }
                            },
                            style = NoopType.subhead, color = Palette.textPrimary,
                        )
                    }
                    Text(
                        "Still means awake without walking around: sitting, standing still or lying awake. " +
                            "A wrist band can't reliably tell those apart, so they are counted together. " +
                            "Getting up and moving for a few minutes every 30 minutes breaks up a still stretch.",
                        style = NoopType.footnote, color = Palette.textTertiary,
                    )
                }
            }
        }
    }
}

@Composable
private fun BalanceRow(label: String, seconds: Long, color: Color, note: String?) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Box(Modifier.size(10.dp).background(color, CircleShape))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = NoopType.subhead, color = Palette.textPrimary)
            if (note != null) Text(note, style = NoopType.caption, color = Palette.textTertiary)
        }
        Text(dayBalanceHm(seconds), style = NoopType.captionNumber, color = Palette.textPrimary)
    }
}
