// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import android.graphics.Bitmap
import androidx.compose.foundation.Image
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
import androidx.compose.ui.graphics.asImageBitmap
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
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.math.roundToInt

private data class LayerDrag(val id: String, val start: Int, val offset: Float = 0f) {
    fun target(stride: Float, last: Int) = (start + (offset / stride).roundToInt()).coerceIn(0, last)
}

@Composable
internal fun LayerStack(
    studio: Studio, drawing: Drawing, maxHeight: Dp, editContent: () -> Unit, rename: (Layer) -> Unit,
) {
    val layers = drawing.layers.asReversed()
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
                var options by remember { mutableStateOf(false) }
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
                    onClick = {
                        if (selected) options = true else studio.selectLayer(layer.id)
                    },
                    modifier = Modifier.zIndex(if (moving?.id == layer.id) 1f else 0f)
                        .offset { IntOffset(0, adjustment.roundToInt()) },
                    shape = RoundedCornerShape(16.dp),
                    color = if (selected) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    Row(Modifier.fillMaxWidth().height(52.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(48.dp).semantics {
                                contentDescription = if (layer.locked) "Locked layer" else "Drag ${layer.name} to reorder"
                            }.pointerInput(layer.id, stride, layer.locked) {
                                    if (layer.locked) return@pointerInput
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
                        LayerThumbnail(studio, drawing, layer)
                        Column(Modifier.weight(1f)) {
                            Text(layer.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (layer.locked) Text("Locked", style = MaterialTheme.typography.labelSmall)
                        }
                        IconButton(onClick = { studio.toggleVisibility(layer.id) }) {
                            Icon(painterResource(if (layer.visible) R.drawable.ic_visible else R.drawable.ic_hidden),
                                if (layer.visible) "Hide ${layer.name}" else "Show ${layer.name}")
                        }
                        LayerOptions(studio, layer, index, layers.size, options, { options = it }, editContent,
                            { rename(layer) }, mergeDestination(drawing.layers, layer.id))
                    }
                }
            }
        }
    }
}

@Composable
private fun LayerThumbnail(studio: Studio, drawing: Drawing, layer: Layer) {
    val thumbnail by produceState<Bitmap?>(null, layer.strokes, layer.image, layer.placement, layer.text) {
        value = suspendCoroutine { continuation ->
            studio.previewLayer(drawing, layer) { continuation.resume(it) }
        }
    }
    Surface(Modifier.padding(end = 8.dp).size(34.dp), shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surface) {
        thumbnail?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize().padding(2.dp)) }
    }
}

@Composable
private fun LayerOptions(
    studio: Studio, layer: Layer, index: Int, count: Int, open: Boolean, show: (Boolean) -> Unit,
    editContent: () -> Unit, rename: () -> Unit, mergeTarget: Layer?,
) {
    var blending by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    var merging by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { studio.selectLayer(layer.id); show(true) }) {
            Icon(painterResource(R.drawable.ic_more), "Options for ${layer.name}")
        }
        DropdownMenu(open, { show(false) }) {
            if (layer.image != null || layer.text != null) DropdownMenuItem(
                text = { Text(if (layer.text == null) "Edit image" else "Edit text") },
                onClick = { show(false); editContent() }, enabled = !layer.locked)
            DropdownMenuItem(text = { Text("Rename") }, onClick = { show(false); rename() })
            DropdownMenuItem(text = { Text("Duplicate") }, onClick = { show(false); studio.duplicateLayer(layer.id) },
                enabled = count < MAX_LAYERS)
            DropdownMenuItem(text = { Text(if (layer.locked) "Unlock layer" else "Lock layer") },
                onClick = { show(false); studio.toggleLock(layer.id) })
            DropdownMenuItem(text = { Text("Blend mode · ${layer.blend.name}") },
                onClick = { show(false); blending = true }, enabled = !layer.locked)
            DropdownMenuItem(text = { Text("Move up") }, enabled = !layer.locked && index > 0,
                onClick = { show(false); studio.moveLayer(layer.id, 1) })
            DropdownMenuItem(text = { Text("Move down") }, enabled = !layer.locked && index < count - 1,
                onClick = { show(false); studio.moveLayer(layer.id, -1) })
            DropdownMenuItem(text = { Text("Merge down") }, enabled = mergeTarget != null && !studio.mergingLayers,
                onClick = { show(false); merging = true })
            DropdownMenuItem(text = { Text("Clear layer") }, enabled = !layer.locked,
                onClick = { show(false); clearing = true })
            DropdownMenuItem(text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                enabled = !layer.locked && count > 1, onClick = { show(false); studio.removeLayer(layer.id) })
        }
        DropdownMenu(blending, { blending = false }) {
            LayerBlend.entries.forEach { mode ->
                DropdownMenuItem(text = { Text(mode.name) }, enabled = mode.supported, onClick = {
                    studio.blend(layer.id, mode)
                    blending = false
                }, leadingIcon = {
                    if (mode == layer.blend) Icon(painterResource(R.drawable.ic_done), "Selected")
                })
            }
        }
    }
    if (clearing) ConfirmDialog("Clear ${layer.name}?", "You can undo this while editing.", "Clear",
        { clearing = false }, { studio.clearLayer(layer.id); clearing = false })
    if (merging && mergeTarget != null) ConfirmDialog("Merge down?",
        "Merge ${layer.name} into ${mergeTarget.name} as one raster layer. You can undo this while editing.", "Merge",
        { merging = false }, { studio.mergeDown(layer.id); merging = false })
}
