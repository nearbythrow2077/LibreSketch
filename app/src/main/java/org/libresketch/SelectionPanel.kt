// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
internal fun SelectionPanel(
    studio: Studio, active: Layer?, canAddLayer: Boolean,
    tool: SelectionTool, chooseTool: (SelectionTool) -> Unit,
    combine: SelectionCombine, chooseCombine: (SelectionCombine) -> Unit,
    tolerance: Int, changeTolerance: (Int) -> Unit,
    moveOutline: Boolean, toggleMove: () -> Unit, close: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var more by remember { mutableStateOf(false) }
    val selected = studio.pixelSelection != null
    val ready = selected && !studio.selectionBusy && active?.hasSelectablePixels == true
    val canCut = ready && active?.locked == false
    Surface(modifier, color = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 2.dp) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Selection", style = MaterialTheme.typography.titleMedium)
                    if (active != null) Text(active.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelMedium)
                }
                IconButton(onClick = close) {
                    Icon(painterResource(R.drawable.ic_close), "Close selection")
                }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SelectionTool.entries.filterNot { it == SelectionTool.MoveOutline }.forEach { option ->
                    FilterChip(tool == option && !moveOutline, { chooseTool(option) },
                        label = { Text(option.label) }, enabled = !studio.selectionBusy)
                }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SelectionCombine.entries.forEach { option ->
                    FilterChip(combine == option && !moveOutline, { chooseCombine(option) },
                        label = { Text(option.name) }, enabled = !studio.selectionBusy)
                }
                FilterChip(moveOutline, toggleMove, label = { Text(SelectionTool.MoveOutline.label) },
                    enabled = selected && !studio.selectionBusy)
            }
            if (tool == SelectionTool.Magic && !moveOutline) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Tolerance", style = MaterialTheme.typography.labelMedium)
                    Slider(tolerance.toFloat(), { changeTolerance(it.roundToInt()) }, valueRange = 0f..255f,
                        enabled = !studio.selectionBusy,
                        modifier = Modifier.weight(1f).semantics { contentDescription = "Magic tolerance" })
                    Text(tolerance.toString(), style = MaterialTheme.typography.labelMedium)
                }
            }
            if (studio.selectionBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { studio.prepareSelectionEdit(SelectionAction.Move) },
                    enabled = canCut && canAddLayer) { Text("Move to layer") }
                TextButton(onClick = { studio.prepareSelectionEdit(SelectionAction.Duplicate) },
                    enabled = ready && canAddLayer) { Text("Duplicate") }
                Spacer(Modifier.weight(1f))
                Box {
                    IconButton(onClick = { more = true }, enabled = selected && !studio.selectionBusy) {
                        Icon(painterResource(R.drawable.ic_more), "Selection actions")
                    }
                    DropdownMenu(more, { more = false }) {
                        DropdownMenuItem(text = { Text("Invert") }, onClick = { more = false; studio.invertSelection() })
                        DropdownMenuItem(text = { Text("Deselect") }, onClick = { more = false; studio.clearSelection() })
                        DropdownMenuItem(text = { Text("Clear pixels") }, enabled = canCut,
                            onClick = { more = false; studio.prepareSelectionEdit(SelectionAction.Clear) })
                    }
                }
            }
        }
    }
}
