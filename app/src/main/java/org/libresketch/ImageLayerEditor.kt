// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.roundToInt

internal enum class ImageEditMode { Crop, Transform }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ImageLayerEditor(
    drawing: Drawing,
    layer: Layer,
    dismiss: () -> Unit,
    initialMode: ImageEditMode = ImageEditMode.Crop,
    creatingFromPhoto: Boolean = false,
    applying: Boolean = false,
    apply: (ImagePlacement) -> Unit,
) {
    var placement by rememberSaveable(layer.id, stateSaver = placementSaver) { mutableStateOf(layer.placement) }
    var mode by rememberSaveable(layer.id) { mutableStateOf(initialMode) }
    var shape by rememberSaveable { mutableStateOf(layer.placement.crop?.shape ?: CropShape.Rectangle) }
    val crop = placement.crop
    var feather by remember(crop?.featherPx) { mutableFloatStateOf((crop?.featherPx ?: 0).toFloat()) }
    val accent = MaterialTheme.colorScheme.primary.toArgb()
    val backdrop = MaterialTheme.colorScheme.surfaceContainerHighest
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(if (creatingFromPhoto) "Crop photo" else "Edit image") },
                    navigationIcon = { TextButton(onClick = dismiss) { Text("Cancel") } },
                    actions = {
                        TextButton(enabled = !applying, onClick = { apply(placement.withFeather(feather)) }) {
                            Text(if (creatingFromPhoto) "Create drawing" else "Apply")
                        }
                    },
                )
            },
        ) { insets ->
            Column(Modifier.fillMaxSize().padding(insets)) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!creatingFromPhoto) {
                        ImageEditMode.entries.forEach { option ->
                            FilterChip(mode == option, {
                                placement = placement.withFeather(feather)
                                mode = option
                            }, label = { Text(option.name) })
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    if (mode == ImageEditMode.Transform) {
                        TextButton(onClick = { placement = placement.copy(flipped = !placement.flipped) }) {
                            Text("Flip")
                        }
                    }
                    TextButton(onClick = {
                        placement = if (mode == ImageEditMode.Crop) placement.copy(crop = null)
                        else ImagePlacement(crop = placement.crop)
                    }) { Text(if (mode == ImageEditMode.Crop) "Clear crop" else "Reset transform") }
                }
                if (mode == ImageEditMode.Crop && !creatingFromPhoto) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        CropShape.entries.forEach { option ->
                            FilterChip(shape == option, { shape = option }, label = { Text(option.label) })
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
                            onClick = { crop?.let { placement = placement.copy(crop = it.copy(inverted = !it.inverted)) } },
                            label = { Text("Invert") },
                        )
                        Text("Feather", style = MaterialTheme.typography.labelMedium)
                        Slider(
                            value = feather,
                            onValueChange = { feather = it },
                            onValueChangeFinished = { placement = placement.withFeather(feather) },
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
                        it.bind(drawing, layer, placement, mode, shape, accent)
                        it.onChange = { updated -> placement = updated }
                    },
                )
                Text(
                    when {
                        mode == ImageEditMode.Transform -> "Drag to move. Pinch, twist, or drag a corner to resize and rotate."
                        shape == CropShape.Freeform -> "Trace the shape. Use Invert to keep the outside."
                        else -> "Drag to mark a crop. Move it from inside or resize it from a handle."
                    },
                    Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

private fun ImagePlacement.withFeather(feather: Float) =
    copy(crop = crop?.copy(featherPx = feather.roundToInt()))

private val placementSaver = Saver<ImagePlacement, FloatArray>(
    save = { placement ->
        val crop = placement.crop
        FloatArray(9 + (crop?.points?.size ?: 0) * 2).apply {
            this[0] = placement.centerX
            this[1] = placement.centerY
            this[2] = placement.scale
            this[3] = placement.rotation
            this[4] = (crop?.shape?.ordinal ?: -1).toFloat()
            this[5] = -2f
            this[6] = if (crop?.inverted == true) 1f else 0f
            this[7] = (crop?.featherPx ?: 0).toFloat()
            this[8] = if (placement.flipped) 1f else 0f
            crop?.points?.forEachIndexed { index, point ->
                this[9 + index * 2] = point.x
                this[10 + index * 2] = point.y
            }
        }
    },
    restore = { saved ->
        val hasFlip = saved.getOrNull(5) == -2f
        val crop = CropShape.entries.getOrNull(saved[4].toInt())?.let { shape ->
            val hasEffects = hasFlip || saved.getOrNull(5) == -1f
            val pointStart = if (hasFlip) 9 else if (hasEffects) 8 else 5
            Crop(shape, (pointStart until saved.size step 2).map { Point(saved[it], saved[it + 1]) },
                inverted = hasEffects && saved[6] == 1f,
                featherPx = if (hasEffects) saved[7].toInt() else 0)
        }
        ImagePlacement(saved[0], saved[1], saved[2], saved[3], crop, hasFlip && saved[8] == 1f)
    },
)
