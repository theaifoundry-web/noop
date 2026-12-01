package com.noop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.noop.R
import kotlinx.coroutines.delay

/**
 * The floating "workout in progress" pill. AppRoot draws it over every screen while a workout is
 * recording and the full-screen live-workout view is closed, so the user can browse the rest of the app
 * mid-session and get back to the workout in one tap from anywhere.
 *
 * It reads only what the live-workout view itself shows: the same [ActiveWorkoutClock] elapsed time and
 * the same smoothed live [bpm]. A paused session shows its frozen clock with a hollow dot, so a stopped
 * clock never reads as a stalled one.
 *
 * Placement is the caller's job. AppRoot anchors it bottom-START, above the bottom bar, because the AI
 * coach button on Today / Cerebral owns bottom-END; the two must never overlap.
 */
@Composable
internal fun ActiveWorkoutPill(
    workout: AppViewModel.ActiveWorkout,
    bpm: Int?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(workout.startMs) {
        while (true) { nowMs = System.currentTimeMillis(); delay(1000) }
    }
    val elapsedS = ActiveWorkoutClock.activeElapsedSeconds(
        startMs = workout.startMs, pausedAtMs = workout.pausedAtMs,
        pausedDurationMs = workout.pausedDurationMs, nowMs = nowMs,
    )
    val paused = workout.pausedAtMs != null
    val description = uiString(R.string.workout_pill_return_to_workout, workout.sport.name)
    val shape = RoundedCornerShape(50)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Metrics.space8),
        modifier = modifier
            .heightIn(min = 44.dp)
            .shadow(8.dp, shape)
            .clip(shape)
            .background(Palette.surfaceOverlay)
            .border(1.dp, Palette.metricRose.copy(alpha = 0.55f), shape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = description }
            .padding(horizontal = Metrics.space14, vertical = Metrics.space10),
    ) {
        // Recording dot: solid while recording, a hollow ring while paused.
        Box(
            Modifier
                .size(9.dp)
                .clip(CircleShape)
                .then(
                    if (paused) Modifier.border(1.5.dp, Palette.metricRose, CircleShape)
                    else Modifier.background(Palette.metricRose),
                ),
        )
        Text(elapsedClock(elapsedS), style = NoopType.number(15f), color = Palette.textPrimary)
        Icon(
            Icons.Filled.Favorite, contentDescription = null,
            tint = Palette.metricRose, modifier = Modifier.size(14.dp),
        )
        Text(bpm?.toString() ?: "—", style = NoopType.number(15f), color = Palette.textPrimary)
    }
}
