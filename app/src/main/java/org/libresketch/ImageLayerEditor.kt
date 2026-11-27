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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

internal enum class ImageEditMode { Crop, Transform }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ImageLayerEditor(
    drawing: Drawing,
    layer: Layer,
    dismiss: () -> Unit,
    apply: (ImagePlacement) -> Unit,
) {
    var placement by rememberSaveable(layer.id, stateSaver = placementSaver) { mutableStateOf(layer.placement) }
    var mode by rememberSaveable { mutableStateOf(ImageEditMode.Crop) }
    var shape by rememberSaveable { mutableStateOf(layer.placement.crop?.shape ?: CropShape.Rectangle) }
    val accent = MaterialTheme.colorScheme.primary.toArgb()
    val backdrop = MaterialTheme.colorScheme.surfaceContainerHighest
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("Edit image") },
                    navigationIcon = { TextButton(onClick = dismiss) { Text("Cancel") } },
                    actions = { TextButton(onClick = { apply(placement) }) { Text("Apply") } },
                )
            },
        ) { insets ->
            Column(Modifier.fillMaxSize().padding(insets)) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ImageEditMode.entries.forEach { option ->
                        FilterChip(mode == option, { mode = option }, label = { Text(option.name) })
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = {
                        placement = if (mode == ImageEditMode.Crop) placement.copy(crop = null)
                        else ImagePlacement(crop = placement.crop)
                    }) { Text(if (mode == ImageEditMode.Crop) "Clear crop" else "Reset transform") }
                }
                if (mode == ImageEditMode.Crop) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        CropShape.entries.forEach { option ->
                            FilterChip(shape == option, { shape = option }, label = { Text(option.label) })
                        }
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
                        shape == CropShape.Freeform -> "Trace around the area you want to keep."
                        else -> "Drag across the image to draw the crop."
                    },
                    Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

private val placementSaver = Saver<ImagePlacement, FloatArray>(
    save = { placement ->
        val crop = placement.crop
        FloatArray(5 + (crop?.points?.size ?: 0) * 2).apply {
            this[0] = placement.centerX
            this[1] = placement.centerY
            this[2] = placement.scale
            this[3] = placement.rotation
            this[4] = (crop?.shape?.ordinal ?: -1).toFloat()
            crop?.points?.forEachIndexed { index, point ->
                this[5 + index * 2] = point.x
                this[6 + index * 2] = point.y
            }
        }
    },
    restore = { saved ->
        val crop = CropShape.entries.getOrNull(saved[4].toInt())?.let { shape ->
            Crop(shape, (5 until saved.size step 2).map { Point(saved[it], saved[it + 1]) })
        }
        ImagePlacement(saved[0], saved[1], saved[2], saved[3], crop)
    },
)
