// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import android.graphics.Color as AndroidColor
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditorScreen(studio: Studio, drawing: Drawing, snackbar: SnackbarHostState) {
    var menu by remember { mutableStateOf(false) }
    var layers by rememberSaveable { mutableStateOf(false) }
    var colorPicker by rememberSaveable { mutableStateOf(false) }
    var rename by rememberSaveable { mutableStateOf(false) }
    var clear by rememberSaveable { mutableStateOf(false) }
    var zoomReset by remember { mutableIntStateOf(0) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) {
        it?.let(studio::export)
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) {
        it?.let(studio::importImage)
    }
    val active = drawing.layers.firstOrNull { it.id == studio.activeLayer }
    val border = MaterialTheme.colorScheme.outline.toArgb()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(drawing.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { TextButton(onClick = studio::back) { Text("Library") } },
                actions = {
                    Box {
                        TextButton(onClick = { menu = true }) { Text("Options") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("Rename drawing") }, onClick = { menu = false; rename = true })
                            DropdownMenuItem(text = { Text("Import image") }, onClick = { menu = false; import.launch("image/*") },
                                enabled = drawing.layers.size < MAX_LAYERS)
                            DropdownMenuItem(text = { Text("Export PNG") }, onClick = {
                                menu = false
                                val name = drawing.title.map { if (it == '/' || it == '\\' || it.isISOControl()) '_' else it }
                                    .joinToString("")
                                export.launch("$name.png")
                            })
                            DropdownMenuItem(text = { Text("Fit canvas") }, onClick = { menu = false; zoomReset++ })
                            DropdownMenuItem(text = { Text("Clear current layer") }, onClick = { menu = false; clear = true })
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { insets ->
        Column(Modifier.padding(insets).fillMaxSize()) {
            Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = studio::undo, enabled = studio.canUndo) { Text("Undo") }
                    TextButton(onClick = studio::redo, enabled = studio.canRedo) { Text("Redo") }
                    TextButton(onClick = { layers = true }) { Text("Layers · ${drawing.layers.size}") }
                    if (studio.saveFailed) TextButton(onClick = studio::retrySave) { Text("Retry save") }
                    else Text(if (studio.saving) "Saving…" else "Saved on device",
                        modifier = Modifier.padding(horizontal = 6.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val paper: @Composable (Modifier) -> Unit = { modifier ->
                    Box(
                        modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        key(zoomReset) {
                            AndroidView(
                                modifier = Modifier.fillMaxSize(),
                                factory = { PaperView(it) },
                                update = {
                                    it.bind(drawing, studio.activeLayer, border)
                                    it.brush = studio.brush
                                    it.onStroke = studio::stroke
                                },
                            )
                        }
                        if (active?.visible == false) Surface(
                            Modifier.align(Alignment.TopCenter), shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        ) { Text("Current layer is hidden", Modifier.padding(10.dp)) }
                    }
                }
                if (maxWidth >= 600.dp && maxHeight < 540.dp) {
                    Row(Modifier.fillMaxSize()) {
                        paper(Modifier.weight(1f).fillMaxHeight())
                        Box(Modifier.width(292.dp)) { BrushTray(studio) { colorPicker = true } }
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        paper(Modifier.weight(1f).fillMaxWidth())
                        BrushTray(studio) { colorPicker = true }
                    }
                }
            }
        }
    }
    if (layers) ModalBottomSheet(onDismissRequest = { layers = false }) { LayerPanel(studio, drawing) }
    if (colorPicker) ColorDialog(studio.brush.color, { colorPicker = false }) {
        studio.brush = studio.brush.copy(color = it)
        colorPicker = false
    }
    if (rename) NameDialog("Rename drawing", drawing.title, { rename = false }) {
        studio.rename(it)
        rename = false
    }
    if (clear) ConfirmDialog("Clear current layer?", "You can undo this while editing.", "Clear",
        { clear = false }, { studio.clearLayer(); clear = false })
}

private val swatches = listOf(
    "Charcoal" to 0xFF2D363C, "White" to 0xFFFFFFFF, "Fern" to 0xFF507D4A,
    "Marigold" to 0xFFC58335, "Coral" to 0xFFCB5967, "Iris" to 0xFF7866BE,
    "Blue" to 0xFF4269B3, "Teal" to 0xFF30847D,
)

@Composable
private fun BrushTray(studio: Studio, chooseColor: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(color = scheme.surface) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Tool.entries.forEach { tool ->
                    FilterChip(selected = studio.brush.tool == tool, onClick = { studio.brush = studio.brush.copy(tool = tool) },
                        label = { Text(tool.name) })
                }
                TextButton(onClick = chooseColor) { Text("Color") }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                swatches.forEach { (name, argb) ->
                    val selectedColor = studio.brush.color == argb.toInt() && studio.brush.tool != Tool.Eraser
                    Box(
                        Modifier.size(42.dp).clip(CircleShape)
                            .clickable(role = Role.Button) {
                                val tool = if (studio.brush.tool == Tool.Eraser) Tool.Pen else studio.brush.tool
                                studio.brush = studio.brush.copy(color = argb.toInt(), tool = tool)
                            }
                            .semantics { contentDescription = name; selected = selectedColor },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(Modifier.size(if (selectedColor) 34.dp else 28.dp)
                            .background(Color(argb), CircleShape)
                            .border(if (selectedColor) 3.dp else 1.dp,
                                if (selectedColor) scheme.primary else scheme.outlineVariant, CircleShape))
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Size", style = MaterialTheme.typography.labelLarge)
                Slider(value = studio.brush.width, onValueChange = { studio.brush = studio.brush.copy(width = it) },
                    valueRange = 1f..140f, modifier = Modifier.weight(1f).semantics { contentDescription = "Brush size" })
                Text("${studio.brush.width.roundToInt()} px", Modifier.width(54.dp),
                    style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun LayerPanel(studio: Studio, drawing: Drawing) {
    var renameId by rememberSaveable { mutableStateOf<String?>(null) }
    val active = drawing.layers.firstOrNull { it.id == studio.activeLayer }
    val index = drawing.layers.indexOf(active)
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            Text("Layers", style = MaterialTheme.typography.headlineSmall)
            FilledTonalButton(onClick = { studio.addLayer() }, enabled = drawing.layers.size < MAX_LAYERS) {
                Text("Add layer")
            }
        }
        LazyColumn(Modifier.heightIn(max = 260.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(drawing.layers.asReversed(), key = { it.id }) { layer ->
                val selected = layer.id == active?.id
                Surface(
                    onClick = { studio.selectLayer(layer.id) },
                    shape = RoundedCornerShape(16.dp),
                    color = if (selected) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    Row(Modifier.fillMaxWidth().padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected, onClick = null, modifier = Modifier.padding(end = 10.dp))
                        Text(layer.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        TextButton(onClick = { studio.toggleVisibility(layer.id) }) {
                            Text(if (layer.visible) "Hide" else "Show")
                        }
                    }
                }
            }
        }
        active?.let { layer ->
            var opacity by remember(layer.id, layer.opacity) { mutableFloatStateOf(layer.opacity) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Opacity", style = MaterialTheme.typography.labelLarge)
                Slider(opacity, { opacity = it }, modifier = Modifier.weight(1f).semantics { contentDescription = "Layer opacity" },
                    onValueChangeFinished = { studio.opacity(layer.id, opacity) })
                Text("${(opacity * 100).roundToInt()}%")
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                TextButton(onClick = { renameId = layer.id }) { Text("Rename") }
                TextButton(onClick = { studio.moveLayer(layer.id, 1) }, enabled = index < drawing.layers.lastIndex) { Text("Up") }
                TextButton(onClick = { studio.moveLayer(layer.id, -1) }, enabled = index > 0) { Text("Down") }
                TextButton(onClick = { studio.removeLayer(layer.id) }, enabled = drawing.layers.size > 1) { Text("Delete") }
            }
        }
    }
    drawing.layers.firstOrNull { it.id == renameId }?.let { layer ->
        NameDialog("Rename layer", layer.name, { renameId = null }) {
            studio.renameLayer(layer.id, it)
            renameId = null
        }
    }
}

@Composable
private fun ColorDialog(original: Int, dismiss: () -> Unit, select: (Int) -> Unit) {
    var hex by rememberSaveable { mutableStateOf(String.format(Locale.ROOT, "%06X", original and 0xFFFFFF)) }
    val color = hex.takeIf { it.length == 6 }?.toIntOrNull(16)?.let { it or 0xFF000000.toInt() }
    AlertDialog(
        onDismissRequest = dismiss, title = { Text("Brush color") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.fillMaxWidth().height(44.dp).clip(MaterialTheme.shapes.small)
                    .background(Color(color ?: AndroidColor.TRANSPARENT))
                    .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.small))
                OutlinedTextField(hex, { hex = it.filter { char -> char in "0123456789abcdefABCDEF" }.take(6) },
                    prefix = { Text("#") }, label = { Text("Hex color") }, singleLine = true)
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } },
        confirmButton = { Button(enabled = color != null, onClick = { color?.let(select) }) { Text("Use color") } },
    )
}

@Composable
private fun NameDialog(title: String, original: String, dismiss: () -> Unit, save: (String) -> Unit) {
    var value by rememberSaveable { mutableStateOf(original) }
    AlertDialog(
        onDismissRequest = dismiss, title = { Text(title) },
        text = { OutlinedTextField(value, { value = it.take(80) }, label = { Text("Name") }, singleLine = true) },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } },
        confirmButton = { Button(enabled = value.isNotBlank(), onClick = { save(value.trim()) }) { Text("Save") } },
    )
}
