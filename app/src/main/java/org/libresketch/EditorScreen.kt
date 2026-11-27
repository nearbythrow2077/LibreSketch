// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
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
    var imageEditor by rememberSaveable { mutableStateOf(false) }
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
                            DropdownMenuItem(text = { Text("Edit selected image") }, onClick = { menu = false; imageEditor = true },
                                enabled = active?.image != null)
                            DropdownMenuItem(text = { Text("Export PNG") }, onClick = {
                                menu = false
                                export.launch(exportFilename(drawing.title))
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
    if (layers) ModalBottomSheet(onDismissRequest = { layers = false }) {
        LayerPanel(studio, drawing) {
            layers = false
            imageEditor = true
        }
    }
    if (imageEditor && active?.image != null) {
        ImageLayerEditor(drawing, active, dismiss = { imageEditor = false }) {
            studio.placeImage(active.id, it)
            imageEditor = false
        }
    }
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
@OptIn(ExperimentalMaterial3Api::class)
private fun BrushTray(studio: Studio, chooseColor: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(color = scheme.surface) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Tool.entries.forEach { tool ->
                    TooltipBox(
                        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
                        tooltip = { PlainTooltip { Text(tool.name) } },
                        state = rememberTooltipState(),
                    ) {
                        val icon = when (tool) {
                            Tool.Pen -> R.drawable.ic_pen
                            Tool.Marker -> R.drawable.ic_marker
                            Tool.Eraser -> R.drawable.ic_eraser
                        }
                        FilledTonalIconToggleButton(
                            checked = studio.brush.tool == tool,
                            onCheckedChange = { studio.brush = studio.brush.copy(tool = tool) },
                        ) { Icon(painterResource(icon), contentDescription = tool.name) }
                    }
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
private fun LayerPanel(studio: Studio, drawing: Drawing, editImage: () -> Unit) {
    var renameId by rememberSaveable { mutableStateOf<String?>(null) }
    val active = drawing.layers.firstOrNull { it.id == studio.activeLayer }
    val index = drawing.layers.indexOf(active)
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)) {
        val stackHeight = (maxHeight - 160.dp).coerceIn(52.dp, 220.dp)
        Column {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Text("Layers", style = MaterialTheme.typography.headlineSmall)
                FilledTonalButton(onClick = { studio.addLayer() }, enabled = drawing.layers.size < MAX_LAYERS) {
                    Text("Add layer")
                }
            }
            LayerStack(studio, drawing.layers.asReversed(), stackHeight)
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
                    if (layer.image != null) TextButton(onClick = editImage) { Text("Edit image") }
                    TextButton(onClick = { studio.moveLayer(layer.id, 1) }, enabled = index < drawing.layers.lastIndex) { Text("Up") }
                    TextButton(onClick = { studio.moveLayer(layer.id, -1) }, enabled = index > 0) { Text("Down") }
                    TextButton(onClick = { studio.removeLayer(layer.id) }, enabled = drawing.layers.size > 1) { Text("Delete") }
                }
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
    var color by rememberSaveable { mutableIntStateOf(original) }
    var hex by rememberSaveable { mutableStateOf(colorHex(original)) }
    val hexValid = hex.length == 6 || hex.length == 8
    AlertDialog(
        onDismissRequest = dismiss, title = { Text("Brush color") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Canvas(Modifier.fillMaxWidth().height(36.dp).clip(MaterialTheme.shapes.small)
                    .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.small)) {
                    val tile = 9.dp.toPx()
                    drawRect(Color.White)
                    for (column in 0..(size.width / tile).toInt()) {
                        for (row in 0..(size.height / tile).toInt()) {
                            if ((column + row) % 2 == 0) drawRect(Color(0xFFC3C8CA),
                                Offset(column * tile, row * tile), Size(tile, tile))
                        }
                    }
                    drawRect(Color(color))
                }
                OutlinedTextField(hex, { value ->
                    hex = value.filter { it in "0123456789abcdefABCDEF" }.take(8)
                    if (hex.length == 6) color = (color and 0xFF000000.toInt()) or hex.toInt(16)
                    if (hex.length == 8) {
                        val rgba = hex.toLong(16)
                        color = ((rgba and 255) shl 24 or (rgba shr 8)).toInt()
                    }
                }, prefix = { Text("#") }, label = { Text("Hex color") },
                    placeholder = { Text("RRGGBB or RRGGBBAA") }, singleLine = true,
                    isError = !hexValid, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii))
                listOf("Red" to 16, "Green" to 8, "Blue" to 0, "Alpha" to 24).forEach { (name, shift) ->
                    val channel = color ushr shift and 255
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(name, Modifier.width(45.dp), style = MaterialTheme.typography.labelMedium)
                        Slider(channel.toFloat(), { value ->
                            color = (color and (255 shl shift).inv()) or (value.roundToInt() shl shift)
                            hex = colorHex(color)
                        }, valueRange = 0f..255f, modifier = Modifier.weight(1f).semantics { contentDescription = name })
                        Text(channel.toString(), Modifier.width(30.dp), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } },
        confirmButton = { Button(enabled = hexValid, onClick = { select(color) }) { Text("Use color") } },
    )
}

private fun colorHex(color: Int): String =
    String.format(Locale.ROOT, "%06X%02X", color and 0xFFFFFF, color ushr 24)

@Composable
internal fun NameDialog(title: String, original: String, dismiss: () -> Unit, save: (String) -> Unit) {
    var value by rememberSaveable { mutableStateOf(original) }
    AlertDialog(
        onDismissRequest = dismiss, title = { Text(title) },
        text = { OutlinedTextField(value, { value = it.take(80) }, label = { Text("Name") }, singleLine = true) },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } },
        confirmButton = { Button(enabled = value.isNotBlank(), onClick = { save(value.trim()) }) { Text("Save") } },
    )
}
