// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.mapSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.roundToInt

internal enum class ImageEditMode { Crop, Transform }

internal data class ImageEdits(val placements: Map<String, ImagePlacement>, val order: List<String>, val activeLayer: String)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ImageLayerEditor(
    drawing: Drawing,
    initialLayer: Layer,
    dismiss: () -> Unit,
    initialMode: ImageEditMode = ImageEditMode.Crop,
    creatingFromPhoto: Boolean = false,
    placingSelection: Boolean = false,
    applying: Boolean = false,
    frame: LayerTransform? = null,
    apply: (ImageEdits) -> Unit,
) {
    var selectedId by rememberSaveable(initialLayer.id) { mutableStateOf(initialLayer.id) }
    var drafts by rememberSaveable(initialLayer.id, stateSaver = imageDraftSaver) {
        mutableStateOf<Map<String, ImagePlacement>>(emptyMap())
    }
    var order by rememberSaveable(initialLayer.id, stateSaver = layerOrderSaver) { mutableStateOf(emptyList<String>()) }
    var mode by rememberSaveable(initialLayer.id) { mutableStateOf(initialMode) }
    val layer = drawing.layers.firstOrNull { it.id == selectedId && it.image != null && !it.locked } ?: initialLayer
    val layersById = remember(drawing.layers) { drawing.layers.associateBy { it.id } }
    val orderIds = order.takeIf { it.size == drawing.layers.size && it.toSet() == layersById.keys }
        ?: layersById.keys.toList()
    val preview = if (frame != null) drawing else drawing.copy(layers = orderIds.map { id ->
        val entry = layersById.getValue(id)
        drafts[id]?.let { entry.copy(placement = it) } ?: entry
    })
    val placement = drafts[layer.id] ?: frame?.initial ?: layer.placement
    val crop = placement.crop
    var shape by rememberSaveable(layer.id) { mutableStateOf(crop?.shape ?: CropShape.Rectangle) }
    var feather by remember(crop?.featherPx, layer.id) { mutableFloatStateOf((crop?.featherPx ?: 0).toFloat()) }
    val savePlacement: (ImagePlacement) -> Unit = { value -> drafts = drafts + (layer.id to value) }
    val accent = MaterialTheme.colorScheme.primary.toArgb()
    val backdrop = MaterialTheme.colorScheme.surfaceContainerHighest
    val image = layer.image
    val rotate: (Int) -> Unit = { turn ->
        val pivot = frame?.center(placement) ?: placement.visibleCenter(requireNotNull(image), drawing.width, drawing.height)
        savePlacement(placement.transformed(drawing.width, drawing.height, pivot, pivot,
            placement.scale, placement.rotation + turn))
    }

    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(when {
                        frame != null -> "Transform layer"
                        creatingFromPhoto -> "Crop photo"
                        placingSelection -> "Place selection"
                        else -> "Edit image"
                    }) },
                    navigationIcon = { TextButton(onClick = dismiss) { Text("Cancel") } },
                    actions = {
                        TextButton(enabled = !applying, onClick = {
                            apply(ImageEdits(drafts + (layer.id to placement.withFeather(feather)), orderIds, layer.id))
                        }) { Text(if (creatingFromPhoto) "Create drawing" else "Apply") }
                    },
                )
            },
        ) { insets ->
            Column(Modifier.fillMaxSize().padding(insets)) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (frame == null && !creatingFromPhoto && !placingSelection) ImageEditMode.entries.forEach { option ->
                        FilterChip(mode == option, {
                            savePlacement(placement.withFeather(feather))
                            mode = option
                        }, label = { Text(option.name) })
                    }
                    if (mode == ImageEditMode.Transform || creatingFromPhoto) {
                        IconButton(onClick = { rotate(-90) }) {
                            Icon(painterResource(R.drawable.ic_rotate_left), "Rotate left 90°")
                        }
                        IconButton(onClick = { rotate(90) }) {
                            Icon(painterResource(R.drawable.ic_rotate_right), "Rotate right 90°")
                        }
                    }
                    if (mode == ImageEditMode.Transform) {
                        TextButton(onClick = { savePlacement(placement.copy(flipped = !placement.flipped)) }) {
                            Text("Flip")
                        }
                    }
                    TextButton(onClick = {
                        savePlacement(when {
                            mode == ImageEditMode.Crop -> placement.copy(crop = null)
                            frame != null -> frame.initial
                            placingSelection -> initialLayer.placement
                            else -> ImagePlacement(crop = crop)
                        })
                    }) { Text(if (mode == ImageEditMode.Crop) "Clear crop" else "Reset transform") }
                }
                if (frame == null && mode == ImageEditMode.Transform && !placingSelection) {
                    ImageLayerControls(preview.layers, layer, { selectedId = it }) { offset ->
                        val index = orderIds.indexOf(layer.id)
                        order = buildList {
                            addAll(orderIds)
                            add(index + offset, removeAt(index))
                        }
                    }
                } else if (mode == ImageEditMode.Crop && !creatingFromPhoto && image != null) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        CropShape.entries.forEach { option ->
                            FilterChip(shape == option, {
                                shape = option
                                crop?.takeUnless { it.shape == option }?.let {
                                    savePlacement(placement.copy(
                                        crop = it.convertedTo(option, image.width, image.height).copy(featherPx = feather.roundToInt())))
                                }
                            }, label = { Text(option.label) })
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilterChip(
                            selected = crop?.inverted == true,
                            enabled = crop != null,
                            onClick = { crop?.let { savePlacement(placement.copy(crop = it.copy(inverted = !it.inverted))) } },
                            label = { Text("Invert") },
                        )
                        Text("Feather", style = MaterialTheme.typography.labelMedium)
                        Slider(
                            value = feather,
                            onValueChange = { feather = it },
                            onValueChangeFinished = { savePlacement(placement.withFeather(feather)) },
                            enabled = crop != null,
                            valueRange = 0f..MAX_FEATHER_PX.toFloat(),
                            modifier = Modifier.weight(1f).semantics { contentDescription = "Feather radius" },
                        )
                        Text("${feather.roundToInt()} px", style = MaterialTheme.typography.labelMedium)
                    }
                }
                AndroidView(
                    modifier = Modifier.weight(1f).fillMaxWidth().background(backdrop),
                    factory = { ImageEditView(it) },
                    update = {
                        it.bind(preview, layer, placement, mode, shape, accent, frame)
                        it.onChange = savePlacement
                        it.onLayerPicked = { id -> if (!placingSelection) selectedId = id }
                    },
                )
                Text(
                    when {
                        mode == ImageEditMode.Transform -> "Drag to move. Pinch or use a corner handle to resize and rotate."
                        shape == CropShape.Freeform -> "Drag inside the outline to move it. Start outside to draw a new one."
                        else -> "Drag inside to move the crop, or drag a handle or edge to resize it."
                    },
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun ImageLayerControls(layers: List<Layer>, selected: Layer, select: (String) -> Unit, move: (Int) -> Unit) {
    var choosing by remember { mutableStateOf(false) }
    var ordering by remember { mutableStateOf(false) }
    val images = layers.withIndex().filter { it.value.image != null && !it.value.locked }.asReversed()
    val nameCounts = images.groupingBy { it.value.name }.eachCount()
    val index = layers.indexOfFirst { it.id == selected.id }
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            TextButton(onClick = { choosing = true }, enabled = images.size > 1,
                modifier = Modifier.semantics { contentDescription = "Choose image layer" }) {
                Text(selected.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            DropdownMenu(choosing, { choosing = false }) {
                images.forEach { (position, layer) ->
                    val label = if (nameCounts.getValue(layer.name) > 1) "${layer.name} · Layer ${position + 1}" else layer.name
                    DropdownMenuItem(text = { Text(label) }, onClick = { choosing = false; select(layer.id) },
                        enabled = layer.id != selected.id)
                }
            }
        }
        Box {
            IconButton(onClick = { ordering = true }, enabled = layers.size > 1) {
                Icon(painterResource(R.drawable.ic_layers), "Image layer order")
            }
            DropdownMenu(ordering, { ordering = false }) {
                DropdownMenuItem(text = { Text("Move up") }, enabled = index in 0 until layers.lastIndex,
                    onClick = { ordering = false; move(1) })
                DropdownMenuItem(text = { Text("Move down") }, enabled = index > 0,
                    onClick = { ordering = false; move(-1) })
            }
        }
    }
}

private fun ImagePlacement.withFeather(feather: Float) =
    copy(crop = crop?.copy(featherPx = feather.roundToInt()))

private val layerOrderSaver = listSaver<List<String>, String>(save = { it }, restore = { it.toList() })

private val imageDraftSaver = mapSaver<Map<String, ImagePlacement>>(
    save = { entries ->
        entries.mapValues { (_, value) ->
            val crop = value.crop
            FloatArray(8 + (crop?.points?.size ?: 0) * 2).apply {
                this[0] = value.centerX
                this[1] = value.centerY
                this[2] = value.scale
                this[3] = value.rotation
                this[4] = if (value.flipped) 1f else 0f
                this[5] = (crop?.shape?.ordinal ?: -1).toFloat()
                this[6] = if (crop?.inverted == true) 1f else 0f
                this[7] = (crop?.featherPx ?: 0).toFloat()
                crop?.points?.forEachIndexed { index, point ->
                    this[8 + index * 2] = point.x
                    this[9 + index * 2] = point.y
                }
            }
        }
    },
    restore = { entries ->
        entries.mapValues { (_, value) ->
            val saved = value as FloatArray
            val crop = CropShape.entries.getOrNull(saved[5].toInt())?.let { shape ->
                Crop(shape, (8 until saved.size step 2).map { Point(saved[it], saved[it + 1]) },
                    inverted = saved[6] == 1f, featherPx = saved[7].toInt())
            }
            ImagePlacement(saved[0], saved[1], saved[2], saved[3], crop, saved[4] == 1f)
        }
    },
)
