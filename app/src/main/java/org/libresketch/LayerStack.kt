// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private data class LayerDrag(val id: String, val start: Int, val offset: Float = 0f) {
    fun target(stride: Float, last: Int) = (start + (offset / stride).roundToInt()).coerceIn(0, last)
}

@Composable
internal fun LayerStack(studio: Studio, layers: List<Layer>, maxHeight: Dp) {
    val scroll = rememberScrollState()
    val stride = with(LocalDensity.current) { 58.dp.toPx() }
    var viewport by remember { mutableIntStateOf(0) }
    var drag by remember { mutableStateOf<LayerDrag?>(null) }
    val currentLayers by rememberUpdatedState(layers)
    val center = drag?.let { it.start * stride + stride / 2 + it.offset - scroll.value }
    val scrollDirection = when {
        center == null -> 0
        center < stride / 2 -> -1
        center > viewport - stride / 2 -> 1
        else -> 0
    }
    LaunchedEffect(scrollDirection) {
        if (scrollDirection != 0) {
            while (drag != null) {
                val moved = scroll.scrollBy(scrollDirection * 8f)
                if (moved == 0f) break
                drag = drag?.let { it.copy(offset = it.offset + moved) }
                delay(16)
            }
        }
    }
    Column(
        Modifier.heightIn(max = maxHeight).onSizeChanged { viewport = it.height }
            .verticalScroll(scroll, enabled = drag == null),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        layers.forEachIndexed { index, layer ->
            key(layer.id) {
                val moving = drag
                val target = moving?.target(stride, layers.lastIndex)
                val adjustment = when {
                    moving == null || target == null -> 0f
                    moving.id == layer.id -> moving.offset.coerceIn(-moving.start * stride, (layers.lastIndex - moving.start) * stride)
                    index > moving.start && index <= target -> -stride
                    index < moving.start && index >= target -> stride
                    else -> 0f
                }
                val selected = layer.id == studio.activeLayer
                Surface(
                    onClick = { studio.selectLayer(layer.id) },
                    modifier = Modifier.zIndex(if (moving?.id == layer.id) 1f else 0f)
                        .offset { IntOffset(0, adjustment.roundToInt()) },
                    shape = RoundedCornerShape(16.dp),
                    color = if (selected) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    Row(Modifier.fillMaxWidth().height(52.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(48.dp).semantics { contentDescription = "Drag ${layer.name} to reorder" }
                                .pointerInput(layer.id, stride) {
                                    detectDragGestures(
                                        onDragStart = {
                                            val start = currentLayers.indexOfFirst { it.id == layer.id }
                                            if (start >= 0) drag = LayerDrag(layer.id, start)
                                        },
                                        onDragEnd = {
                                            drag?.let { studio.moveLayer(it.id, it.start - it.target(stride, currentLayers.lastIndex)) }
                                            drag = null
                                        },
                                        onDragCancel = { drag = null },
                                    ) { change, amount ->
                                        change.consume()
                                        drag = drag?.let { it.copy(offset = it.offset + amount.y) }
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) { Icon(painterResource(R.drawable.ic_drag), null) }
                        RadioButton(selected, onClick = null, modifier = Modifier.padding(end = 8.dp))
                        Text(layer.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        TextButton(onClick = { studio.toggleVisibility(layer.id) }) {
                            Text(if (layer.visible) "Hide" else "Show")
                        }
                    }
                }
            }
        }
    }
}
