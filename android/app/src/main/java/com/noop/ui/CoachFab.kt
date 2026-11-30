package com.noop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * Fork: the floating AI coach button. Coach no longer has a bottom-bar slot (Cerebral took it), so this
 * round button sits bottom-right on every screen except More and opens [CoachQuickSheet].
 */
@Composable
fun CoachFab(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(56.dp)
            .shadow(6.dp, CircleShape)
            .clip(CircleShape)
            .background(Palette.accent)
            .clickable { onClick() }
            .semantics { contentDescription = "AI coach" },
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = Palette.surfaceBase)
    }
}

/**
 * The sheet the floating button opens: type a question, or tap a shortcut. Like [CoachLauncherSheet] it
 * sends nothing itself; [onSend] hands the text to the Coach screen, which owns consent, sending and errors.
 * A null text just opens the coach.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CoachQuickSheet(onDismiss: () -> Unit, onSend: (String?) -> Unit) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var text by rememberSaveable { mutableStateOf("") }
    val shortcuts = listOf(
        "Log a symptom: " to "Log a symptom: ",
        "Tick a habit: " to "Tick a Cerebral habit: ",
        "How's my Cerebral week?" to null,
        "Log a meal: " to "Log a meal: ",
    )
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, containerColor = Palette.surfaceRaised) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = Metrics.space16, vertical = Metrics.space8),
            verticalArrangement = Arrangement.spacedBy(Metrics.space12),
        ) {
            Overline("AI coach")
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = { Text("Ask or tell the coach anything", style = NoopType.body, color = Palette.textTertiary) },
                    textStyle = NoopType.body.copy(color = Palette.textPrimary),
                    modifier = Modifier.weight(1f),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Palette.accent,
                        unfocusedBorderColor = Palette.hairline,
                        cursorColor = Palette.accent,
                    ),
                    maxLines = 4,
                )
                IconButton(onClick = { onSend(text.trim().ifEmpty { null }) }) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send", tint = Palette.accent)
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Metrics.space8),
                verticalArrangement = Arrangement.spacedBy(Metrics.space8),
            ) {
                shortcuts.forEach { (label, prefix) ->
                    val shape = RoundedCornerShape(Metrics.cornerPill)
                    Text(
                        label.trim().trimEnd(':'),
                        style = NoopType.caption,
                        color = Palette.textPrimary,
                        modifier = Modifier
                            .clip(shape)
                            .background(Palette.surfaceInset)
                            .border(Metrics.divider, Palette.hairline, shape)
                            .clickable {
                                if (prefix == null) onSend("How was my Cerebral week? What helped and what held my score back?")
                                else text = prefix
                            }
                            .padding(horizontal = Metrics.space12, vertical = Metrics.space8),
                    )
                }
            }
            Text(
                "Open the full coach",
                style = NoopType.caption,
                color = Palette.accent,
                modifier = Modifier.clickable { onSend(text.trim().ifEmpty { null }) }.padding(vertical = Metrics.space6),
            )
        }
    }
}
