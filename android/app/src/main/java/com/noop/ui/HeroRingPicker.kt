package com.noop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp

/**
 * Fork: the "Top rings" picker in Customize Today. Three rows (left, middle, right), each a dropdown of every
 * [HeroRing]. Picking a score that another slot already shows swaps the two, so the three stay distinct.
 */
@Composable
internal fun HeroRingPicker(rings: SnapshotStateList<HeroRing>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Top rings", style = NoopType.title2, color = Palette.textPrimary)
            Text("Choose the three scores at the top of Today.", style = NoopType.subhead, color = Palette.textSecondary)
        }
        listOf("Left", "Middle", "Right").forEachIndexed { slot, name ->
            var open by remember { mutableStateOf(false) }
            val current = rings.getOrNull(slot) ?: HeroRing.defaults[slot]
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, style = NoopType.body, color = Palette.textSecondary, modifier = Modifier.width(64.dp))
                Box(Modifier.weight(1f)) {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Palette.surfaceInset)
                            .clickable(onClickLabel = "Change the $name ring") { open = true }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(current.label, style = NoopType.body, color = Palette.textPrimary, modifier = Modifier.weight(1f))
                        Icon(Icons.Filled.ArrowDropDown, contentDescription = null, tint = Palette.textSecondary)
                    }
                    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                        HeroRing.entries.forEach { option ->
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(option.label, style = NoopType.body, color = Palette.textPrimary)
                                        Text(option.blurb, style = NoopType.caption, color = Palette.textTertiary)
                                    }
                                },
                                onClick = {
                                    open = false
                                    val other = rings.indexOf(option)
                                    if (other >= 0 && other != slot) rings[other] = current
                                    if (slot < rings.size) rings[slot] = option
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
