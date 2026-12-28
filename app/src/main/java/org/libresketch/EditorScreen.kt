// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.ui.graphics.Brush as ColorGradient
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.IntSize
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import androidx.compose.ui.viewinterop.AndroidView
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
internal fun EditorScreen(studio: Studio, drawing: Drawing, snackbar: SnackbarHostState, exportPicture: (String) -> Unit) {
    var layers by rememberSaveable { mutableStateOf(false) }
    var brushPanel by rememberSaveable { mutableStateOf(false) }
    var colorTab by rememberSaveable { mutableStateOf(false) }
    var colorPicker by rememberSaveable { mutableStateOf(false) }
    var rename by rememberSaveable { mutableStateOf(false) }
    var clear by rememberSaveable { mutableStateOf(false) }
    var editingText by rememberSaveable(drawing.id) { mutableStateOf(false) }
    var addingText by rememberSaveable(drawing.id) { mutableStateOf(false) }
    var transformId by rememberSaveable(drawing.id) { mutableStateOf<String?>(null) }
    var imageEditorId by rememberSaveable { mutableStateOf<String?>(null) }
    var imageEditorMode by rememberSaveable { mutableStateOf(ImageEditMode.Crop) }
    var gestureSettings by rememberSaveable { mutableStateOf(false) }
    var review by rememberSaveable { mutableStateOf(false) }
    var focus by rememberSaveable(drawing.id) { mutableStateOf(false) }
    var samplingColor by rememberSaveable(drawing.id) { mutableStateOf(false) }
    var selecting by rememberSaveable(drawing.id) { mutableStateOf(false) }
    var selectionTool by rememberSaveable { mutableStateOf(SelectionTool.Lasso) }
    var selectionCombine by rememberSaveable { mutableStateOf(SelectionCombine.Replace) }
    var selectionTolerance by rememberSaveable { mutableIntStateOf(64) }
    var moveOutline by rememberSaveable { mutableStateOf(false) }
    var selectionPanelSize by remember { mutableStateOf(IntSize.Zero) }
    val movingSelection = moveOutline && studio.pixelSelection != null
    var hiddenRails by remember { mutableIntStateOf(0) }
    var showReset by remember(drawing.id) { mutableStateOf(false) }
    var paper by remember { mutableStateOf<PaperView?>(null) }
    val window = LocalWindowInfo.current.containerSize
    val sideRails = with(LocalDensity.current) { window.width > 360.dp.roundToPx() } && window.width > window.height
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val swapSides = sideRails && rtl
    val commandMask = if (swapSides) 2 else 1
    val brushMask = if (swapSides) 1 else 2
    val import = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val center = paper?.viewportCenter() ?: Point(0.5f, 0.5f)
        uri?.let { studio.importImage(it, center) }
    }
    val active = drawing.layers.firstOrNull { it.id == studio.activeLayer }
    val border = MaterialTheme.colorScheme.outline.toArgb()
    val editImage: () -> Unit = {
        imageEditorMode = ImageEditMode.Crop
        imageEditorId = active?.id
        layers = false
    }
    val addPhoto: () -> Unit = {
        layers = false
        brushPanel = false
        import.launch("image/*")
    }
    val closeLayers: () -> Unit = {
        studio.cancelOpacityPreview()
        layers = false
    }
    val closeSelection: () -> Unit = {
        studio.clearSelection()
        selecting = false
        moveOutline = false
    }
    val openSelection: () -> Unit = {
        closeLayers()
        brushPanel = false
        selectionCombine = SelectionCombine.Replace
        selecting = true
    }

    BackHandler(review || focus || samplingColor || layers || brushPanel || selecting) {
        when {
            review -> review = false
            samplingColor -> samplingColor = false
            selecting -> closeSelection()
            layers -> closeLayers()
            brushPanel -> brushPanel = false
            else -> focus = false
        }
    }

    if (review) {
        DrawingReview(studio, drawing, snackbar, { review = false }) { exportPicture(drawing.id) }
    } else Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { insets ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(insets).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
            val displayed = studio.opacityPreview?.let { (id, value) ->
                drawing.copy(layers = drawing.layers.map { if (it.id == id) it.copy(opacity = value) else it })
            } ?: drawing
            val reserved = with(LocalDensity.current) {
                if (sideRails) selectionPanelSize.width.toDp() else selectionPanelSize.height.toDp()
            }
            val canvasSpace = if (!selecting) Modifier else if (sideRails) Modifier.padding(end = reserved)
                else Modifier.padding(bottom = reserved)
            AndroidView(
                modifier = Modifier.fillMaxSize().then(canvasSpace),
                factory = { context -> PaperView(context).also { paper = it } },
                update = {
                    it.brush = studio.brush
                    it.historyTaps = studio.historyTaps
                    it.rotateCanvas = studio.canvasRotation
                    it.verticalRails = sideRails
                    it.reserveRailSpace = !focus && !selecting
                    it.samplingColor = samplingColor
                    it.onStroke = studio::stroke
                    it.onStrokeLimit = { studio.message = "Stroke limit reached. Lift and continue drawing." }
                    it.onUndo = studio::undo
                    it.onRedo = studio::redo
                    it.onColorSampled = { color ->
                        studio.selectColor(color)
                        samplingColor = false
                    }
                    it.onViewportChanged = { changed -> showReset = changed }
                    it.onRailsHidden = { hidden -> hiddenRails = hidden }
                    it.onSelectArea = { region, moved ->
                        studio.selectPixels(region, if (moved) SelectionCombine.Replace else selectionCombine)
                    }
                    it.onMagicSelect = { point -> studio.selectMatchingPixels(point, selectionTolerance, selectionCombine) }
                    it.bindSelection(if (!selecting) null else if (movingSelection) SelectionTool.MoveOutline else selectionTool,
                        studio.pixelSelection, enabled = !studio.selectionBusy)
                    it.bind(displayed, studio.activeLayer, border)
                },
            )

            EditorRail(!focus && !samplingColor && !selecting && hiddenRails and commandMask == 0,
                sideRails, first = true, if (sideRails) Modifier.align(Alignment.CenterStart) else Modifier.align(Alignment.TopCenter)) {
                EditorCommandIcon(R.drawable.ic_done, "Review drawing", { closeLayers(); brushPanel = false; review = true })
                EditorCommandIcon(R.drawable.ic_undo, "Undo", studio::undo, enabled = studio.canUndo)
                EditorCommandIcon(R.drawable.ic_redo, "Redo", studio::redo, enabled = studio.canRedo)
                EditorToolHint("Layers") {
                    IconToggleButton(checked = layers, onCheckedChange = { open ->
                        if (open) { brushPanel = false; layers = true } else closeLayers()
                    }) { Icon(painterResource(R.drawable.ic_layers), "Layers") }
                }
                EditorCommandIcon(R.drawable.ic_focus, "Hide tools", { closeLayers(); brushPanel = false; focus = true })
                EditorMenu(active, drawing.layers.size < MAX_LAYERS, studio::back, { rename = true },
                    addPhoto, editImage, { exportPicture(drawing.id) }, { paper?.resetViewport() },
                    { gestureSettings = true }, { clear = true })
            }
            EditorRail(!focus && !samplingColor && !selecting && hiddenRails and brushMask == 0,
                sideRails, first = false, if (sideRails) Modifier.align(Alignment.CenterEnd) else Modifier.align(Alignment.BottomCenter)) {
                BrushTools(studio) { colors ->
                    closeLayers()
                    brushPanel = !brushPanel || colors != colorTab
                    colorTab = colors
                }
                EditorCommandIcon(R.drawable.ic_transform, "Transform active layer", {
                    closeLayers()
                    brushPanel = false
                    when {
                        active == null -> Unit
                        active.locked -> studio.message = "Unlock the layer to transform it."
                        !active.visible || active.opacity == 0f -> studio.message = "Show the layer before transforming it."
                        active.text != null || active.strokes.isNotEmpty() -> transformId = active.id
                        active.image != null -> {
                            imageEditorMode = ImageEditMode.Transform
                            imageEditorId = active.id
                        }
                        else -> studio.message = "Draw or import an image on this layer first."
                    }
                })
                val canAdd = drawing.layers.size < MAX_LAYERS
                val canEditText = active?.text != null && !active.locked
                val openText: (Boolean) -> Unit = { create ->
                    closeLayers()
                    brushPanel = false
                    addingText = create
                    editingText = true
                }
                Box {
                    var menu by remember { mutableStateOf(false) }
                    EditorCommandIcon(R.drawable.ic_text, "Text", {
                        if (canEditText) menu = true else openText(true)
                    }, enabled = canEditText || canAdd)
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(text = { Text("Edit text") }, onClick = { menu = false; openText(false) })
                        DropdownMenuItem(text = { Text("Add text") }, enabled = canAdd,
                            onClick = { menu = false; openText(true) })
                    }
                }
                EditorCommandIcon(R.drawable.ic_select_region, "Select area", openSelection)
                EditorCommandIcon(R.drawable.ic_image, "Import image", addPhoto, drawing.layers.size < MAX_LAYERS)
            }

            if (selecting) {
                SelectionPanel(
                    studio = studio, active = active, canAddLayer = drawing.layers.size < MAX_LAYERS,
                    tool = selectionTool, chooseTool = { selectionTool = it; moveOutline = false },
                    combine = selectionCombine, chooseCombine = { selectionCombine = it; moveOutline = false },
                    tolerance = selectionTolerance, changeTolerance = { selectionTolerance = it },
                    moveOutline = movingSelection, toggleMove = { moveOutline = !movingSelection }, close = closeSelection,
                    modifier = Modifier
                        .align(if (sideRails) Alignment.CenterEnd else Alignment.BottomCenter)
                        .widthIn(max = if (sideRails) (maxWidth * 0.38f).coerceAtMost(340.dp) else maxWidth)
                        .fillMaxWidth().heightIn(max = if (sideRails) maxHeight else maxHeight * 0.52f)
                        .onSizeChanged { selectionPanelSize = it },
                )
            }

            val panelAlignment = if (sideRails) Alignment.CenterEnd else Alignment.BottomCenter
            val panelSpace = if (sideRails) Modifier.padding(horizontal = 66.dp)
                else Modifier.padding(start = 12.dp, end = 12.dp, bottom = 64.dp, top = 64.dp)
            val panelWidth = if (sideRails) 350.dp else 440.dp
            val panelHeight = (maxHeight - if (sideRails) 16.dp else 128.dp).coerceAtLeast(56.dp)
            if (layers || brushPanel) {
                Surface(
                    Modifier.align(panelAlignment).then(panelSpace).widthIn(max = panelWidth).fillMaxWidth()
                        .heightIn(max = panelHeight),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shadowElevation = 6.dp,
                ) {
                    if (layers) {
                        LayerPanel(studio, drawing, addPhoto, {
                            if (active?.text != null) {
                                closeLayers()
                                addingText = false
                                editingText = true
                            } else editImage()
                        }, closeLayers,
                            stackHeight = (panelHeight - 112.dp).coerceIn(52.dp, 265.dp))
                    } else BrushPanel(studio, colorTab, { colorTab = it }, { colorPicker = true }, {
                        brushPanel = false
                        samplingColor = true
                    }, { brushPanel = false })
                }
            }

            if (showReset && !samplingColor && !selecting && !layers && !brushPanel && hiddenRails == 0) {
                val edge = if (sideRails) Alignment.BottomCenter else Alignment.CenterEnd
                EditorToolHint("Fit canvas", Modifier.align(edge).padding(8.dp)) {
                    FilledTonalIconButton(onClick = { paper?.resetViewport() }) {
                        Icon(painterResource(R.drawable.ic_fit_canvas), "Fit canvas and reset rotation")
                    }
                }
            }
            if (focus && !samplingColor) EditorToolHint("Show tools", Modifier.align(Alignment.BottomEnd).padding(12.dp)) {
                FilledTonalIconButton(onClick = { focus = false }) {
                    Icon(painterResource(R.drawable.ic_exit_focus), "Show tools")
                }
            }
            if (samplingColor) Surface(
                Modifier.align(Alignment.TopCenter).padding(12.dp),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.tertiaryContainer,
                contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
            ) {
                Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Tap the canvas to pick a color", style = MaterialTheme.typography.labelLarge)
                    TextButton(onClick = { samplingColor = false }) { Text("Cancel") }
                }
            } else if (!selecting && (studio.saveFailed || active?.visible == false || active?.locked == true)) {
                Surface(
                    Modifier.align(Alignment.TopCenter).padding(top = if (sideRails || focus) 12.dp else 64.dp),
                    shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.secondaryContainer,
                ) {
                    if (studio.saveFailed) TextButton(onClick = studio::retrySave) { Text("Retry save") }
                    else Text(if (active?.locked == true) "Current layer is locked" else "Current layer is hidden",
                        Modifier.padding(horizontal = 12.dp, vertical = 8.dp), style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
    if (editingText) {
        TextEditor(drawing, studio.activeLayer, if (addingText) null else active, studio.brush.color,
            dismiss = { editingText = false }) {
            studio.applyText(it)
            editingText = false
        }
    }
    studio.importDraft?.let { draft ->
        ImageLayerEditor(draft.drawing, draft.drawing.layers.first { it.id == draft.layerId },
            dismiss = studio::cancelImport, initialMode = ImageEditMode.Transform) {
            studio.applyImageEdits(it, draft)
        }
    }
    studio.selectionDraft?.let { draft ->
        ImageLayerEditor(draft.drawing, draft.drawing.layers.first { it.id == draft.layerId },
            dismiss = studio::cancelSelectionPlacement, initialMode = ImageEditMode.Transform, placingSelection = true) {
            if (studio.applySelectionPlacement(it)) closeSelection()
        }
    }
    drawing.layers.firstOrNull { it.id == transformId }?.let { target ->
        val frame = remember(drawing, target) { LayerTransform(drawing, target) }
        if (frame.bounds.isEmpty) {
            LaunchedEffect(target.id) {
                transformId = null
                studio.message = "This layer has no artwork to transform."
            }
        } else {
            val scope = rememberCoroutineScope()
            var applying by remember { mutableStateOf(false) }
            ImageLayerEditor(drawing, target, dismiss = { transformId = null },
                initialMode = ImageEditMode.Transform, applying = applying, frame = frame) { edits ->
                val placement = edits.placements.getValue(target.id)
                applying = true
                scope.launch {
                    val updated = withContext(Dispatchers.Default) { frame.apply(placement) }
                    if (updated != null) studio.applyLayerTransform(frame, updated)
                    else studio.message = "Image transform exceeds the supported size or position."
                    transformId = null
                }
            }
        }
    }
    drawing.layers.firstOrNull { it.id == imageEditorId && it.image != null && !it.locked }?.let { image ->
        ImageLayerEditor(drawing, image, dismiss = { imageEditorId = null }, initialMode = imageEditorMode) {
            studio.applyImageEdits(it)
            imageEditorId = null
        }
    }
    if (colorPicker) ColorDialog(studio.brush.color, { colorPicker = false }) {
        studio.selectColor(it)
        colorPicker = false
    }
    if (rename) NameDialog("Rename drawing", drawing.title, { rename = false }) {
        studio.rename(it)
        rename = false
    }
    if (clear) ConfirmDialog("Clear current layer?", "You can undo this while editing.", "Clear",
        { clear = false }, { studio.clearLayer(); clear = false })
    if (gestureSettings) AlertDialog(
        onDismissRequest = { gestureSettings = false },
        title = { Text("Canvas gestures") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Use two fingers to pan or pinch to zoom.")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Twist to rotate the canvas", Modifier.weight(1f))
                    Switch(studio.canvasRotation, studio::setCanvasRotationPreference,
                        modifier = Modifier.semantics { contentDescription = "Canvas rotation" })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("History taps", style = MaterialTheme.typography.titleSmall)
                        Text("Tap with two fingers to undo or three to redo.", style = MaterialTheme.typography.bodyMedium)
                    }
                    Switch(studio.historyTaps, studio::setHistoryTapPreference,
                        modifier = Modifier.semantics { contentDescription = "History taps" })
                }
            }
        },
        confirmButton = { TextButton(onClick = { gestureSettings = false }) { Text("Done") } },
    )
}

@Composable
private fun EditorRail(
    visible: Boolean, vertical: Boolean, first: Boolean, modifier: Modifier, controls: @Composable () -> Unit,
) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val sign = if (first != (vertical && rtl)) -1 else 1
    AnimatedVisibility(visible, modifier.padding(6.dp),
        enter = if (vertical) slideInHorizontally { sign * it } + fadeIn() else slideInVertically { sign * it } + fadeIn(),
        exit = if (vertical) slideOutHorizontally { sign * it } + fadeOut() else slideOutVertically { sign * it } + fadeOut()) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 2.dp, shadowElevation = 3.dp,
        ) {
            if (vertical) Column(Modifier.width(52.dp).verticalScroll(rememberScrollState()).padding(vertical = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally) { controls() }
            else Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically) { controls() }
        }
    }
}

@Composable
private fun EditorMenu(
    layer: Layer?, canImport: Boolean, back: () -> Unit, rename: () -> Unit, importImage: () -> Unit,
    editImage: () -> Unit, export: () -> Unit, fit: () -> Unit, gestures: () -> Unit, clear: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        EditorCommandIcon(R.drawable.ic_more, "Options", { open = true })
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem(text = { Text("Rename drawing") }, onClick = { open = false; rename() })
            DropdownMenuItem(text = { Text("Import image") }, onClick = { open = false; importImage() }, enabled = canImport)
            DropdownMenuItem(text = { Text("Edit selected image") }, onClick = { open = false; editImage() },
                enabled = layer?.image != null && !layer.locked)
            DropdownMenuItem(text = { Text("Fit canvas") }, onClick = { open = false; fit() })
            DropdownMenuItem(text = { Text("Canvas gestures") }, onClick = { open = false; gestures() })
            DropdownMenuItem(text = { Text("Clear current layer") }, onClick = { open = false; clear() },
                enabled = layer != null && !layer.locked)
            DropdownMenuItem(text = { Text("Export PNG") }, onClick = { open = false; export() })
            DropdownMenuItem(text = { Text("Back to library") }, onClick = { open = false; back() })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DrawingReview(
    studio: Studio, drawing: Drawing, snackbar: SnackbarHostState, back: () -> Unit, export: () -> Unit,
) {
    val image by produceState<Bitmap?>(null, drawing) {
        value = suspendCoroutine { continuation ->
            studio.previewDrawing(drawing) { continuation.resume(it) }
        }
    }
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(drawing.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { EditorCommandIcon(R.drawable.ic_back, "Return to editor", back) },
            actions = {
                TextButton(onClick = export) { Text("Export PNG") }
                TextButton(onClick = studio::back) { Text("Library") }
            },
        )
    }, snackbarHost = { SnackbarHost(snackbar) }) { insets ->
        Box(Modifier.padding(insets).fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center) {
            image?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
                ?: CircularProgressIndicator()
        }
    }
}

private val swatches = listOf(
    "Charcoal" to 0xFF2D363C, "White" to 0xFFFFFFFF, "Fern" to 0xFF507D4A,
    "Marigold" to 0xFFC58335, "Coral" to 0xFFCB5967, "Iris" to 0xFF7866BE,
    "Blue" to 0xFF4269B3, "Teal" to 0xFF30847D,
)

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun EditorToolHint(label: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState(),
        modifier = modifier,
        content = content,
    )
}

@Composable
private fun EditorCommandIcon(icon: Int, label: String, onClick: () -> Unit, enabled: Boolean = true) {
    EditorToolHint(label) {
        IconButton(onClick = onClick, enabled = enabled) {
            Icon(painterResource(icon), label)
        }
    }
}

@Composable
private fun BrushTools(studio: Studio, togglePanel: (Boolean) -> Unit) {
    Tool.entries.forEach { tool ->
        val active = studio.brush.tool == tool
        val label = if (active) "${tool.name} settings" else tool.name
        EditorToolHint(label) {
            val icon = when (tool) {
                Tool.Pen -> R.drawable.ic_pen
                Tool.Marker -> R.drawable.ic_marker
                Tool.Eraser -> R.drawable.ic_eraser
            }
            FilledTonalIconToggleButton(
                checked = active,
                onCheckedChange = {
                    if (active) togglePanel(false)
                    else studio.brush = studio.brush.copy(tool = tool)
                },
            ) {
                Box(contentAlignment = Alignment.BottomEnd) {
                    Icon(painterResource(icon), label, Modifier.size(26.dp))
                    if (active) Icon(painterResource(R.drawable.ic_brush_settings), null,
                        Modifier.size(14.dp).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape))
                }
            }
        }
    }
    EditorToolHint("Brush color") {
        IconButton(onClick = { togglePanel(true) }) {
            Box(Modifier.size(28.dp).border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                .padding(3.dp).background(Color(studio.brush.color), CircleShape)
                .semantics { contentDescription = "Brush color #${colorHex(studio.brush.color)}" })
        }
    }
}

@Composable
private fun BrushPanel(
    studio: Studio, colors: Boolean, switchTab: (Boolean) -> Unit,
    customColor: () -> Unit, eyedropper: () -> Unit, close: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val brush = studio.brush
    Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            SingleChoiceSegmentedButtonRow(Modifier.weight(1f)) {
                SegmentedButton(!colors, { switchTab(false) }, SegmentedButtonDefaults.itemShape(0, 2),
                    icon = {}) { Text(brush.tool.name, maxLines = 1) }
                SegmentedButton(colors, { switchTab(true) }, SegmentedButtonDefaults.itemShape(1, 2),
                    icon = {}) { Text("Color", maxLines = 1) }
            }
            EditorCommandIcon(R.drawable.ic_eyedropper, "Sample canvas color", eyedropper)
            EditorCommandIcon(R.drawable.ic_close, "Close brush settings", close)
        }
        val brushScroll = rememberScrollState()
        val colorScroll = rememberScrollState()
        Column(Modifier.verticalScroll(if (colors) colorScroll else brushScroll)) {
            StrokePreview(brush)
            if (colors) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Palette", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    TextButton(onClick = customColor) { Text("Spectrum & RGB") }
                }
                swatches.chunked(4).forEach { row ->
                    ColorSwatches(row.map { (name, color) -> name to color.toInt() }, studio)
                }
                if (studio.recentColors.isNotEmpty()) {
                    Text("Recent colors", style = MaterialTheme.typography.labelMedium,
                        color = scheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
                    ColorSwatches(studio.recentColors.map { "#${colorHex(it)}" to it }, studio)
                }
            } else {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Tool.entries.forEach { tool ->
                        FilterChip(brush.tool == tool, { studio.brush = brush.copy(tool = tool) },
                            label = { Text(tool.name) })
                    }
                }
                BrushSlider("Size", brush.width, 1f..140f, "${brush.width.roundToInt()} px") {
                    studio.brush = brush.copy(width = it)
                }
                val alpha = brush.color ushr 24
                BrushSlider("Opacity", alpha.toFloat(), 0f..255f, "${(alpha * 100f / 255).roundToInt()}%") {
                    studio.brush = brush.copy(color = (brush.color and 0xFFFFFF) or (it.roundToInt() shl 24))
                }
            }
        }
    }
}

@Composable
private fun BrushSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>,
    display: String, change: (Float) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.widthIn(min = 52.dp), style = MaterialTheme.typography.labelLarge)
        Slider(value, change, valueRange = range,
            modifier = Modifier.weight(1f).semantics { contentDescription = "Brush $label" })
        Text(display, Modifier.widthIn(min = 42.dp), style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun StrokePreview(brush: Brush) {
    val scheme = MaterialTheme.colorScheme
    val eraser = brush.tool == Tool.Eraser
    val sample = (if (eraser) scheme.surface else Color(brush.color)).copy(alpha = brush.effectiveAlpha / 255f)
    val backdrop = if (eraser) scheme.primary
        else if (android.graphics.Color.luminance(brush.color) > 0.45f) Color(0xFF343940) else Color(0xFFF5F5F5)
    Canvas(Modifier.fillMaxWidth().height(78.dp).clip(MaterialTheme.shapes.medium)
        .background(backdrop)) {
        val line = androidx.compose.ui.graphics.Path().apply {
            moveTo(size.width * 0.12f, size.height * 0.64f)
            cubicTo(size.width * 0.33f, size.height * 0.14f, size.width * 0.38f, size.height * 0.87f,
                size.width * 0.58f, size.height * 0.55f)
            quadraticTo(size.width * 0.73f, size.height * 0.18f, size.width * 0.88f, size.height * 0.43f)
        }
        drawPath(line, sample, style = androidx.compose.ui.graphics.drawscope.Stroke(
            width = (brush.width * 0.25f).dp.toPx().coerceAtLeast(1f), cap = androidx.compose.ui.graphics.StrokeCap.Round))
    }
}

@Composable
private fun ColorSwatches(colors: List<Pair<String, Int>>, studio: Studio) {
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        colors.forEach { (name, color) ->
            val active = studio.brush.color == color && studio.brush.tool != Tool.Eraser
            Box(
                Modifier.size(48.dp).clip(CircleShape)
                    .clickable(role = Role.Button) { studio.selectColor(color) }
                    .semantics { contentDescription = name; selected = active },
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(if (active) 34.dp else 28.dp).background(Color(color), CircleShape)
                    .border(if (active) 3.dp else 1.dp,
                        if (active) scheme.primary else scheme.outlineVariant, CircleShape))
            }
        }
    }
}

@Composable
private fun LayerPanel(
    studio: Studio, drawing: Drawing, importImage: () -> Unit, editContent: () -> Unit,
    close: () -> Unit, stackHeight: androidx.compose.ui.unit.Dp,
) {
    var renameId by rememberSaveable { mutableStateOf<String?>(null) }
    val active = drawing.layers.firstOrNull { it.id == studio.activeLayer }
    Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Layers", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            EditorCommandIcon(R.drawable.ic_image, "Import image layer", importImage, drawing.layers.size < MAX_LAYERS)
            EditorCommandIcon(R.drawable.ic_add, "Add layer", { studio.addLayer() }, drawing.layers.size < MAX_LAYERS)
            EditorCommandIcon(R.drawable.ic_close, "Close layers", close)
        }
        LayerStack(studio, drawing, stackHeight, editContent) { renameId = it.id }
        active?.let { layer ->
            val opacity = studio.opacityPreview?.takeIf { it.first == layer.id }?.second ?: layer.opacity
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconToggleButton(checked = layer.locked, onCheckedChange = {
                    studio.cancelOpacityPreview()
                    studio.toggleLock(layer.id)
                }) {
                    Icon(painterResource(if (layer.locked) R.drawable.ic_lock else R.drawable.ic_unlock),
                        if (layer.locked) "Unlock ${layer.name}" else "Lock ${layer.name}")
                }
                Text("Opacity", style = MaterialTheme.typography.labelLarge)
                Slider(opacity, { studio.previewOpacity(layer.id, it) }, enabled = !layer.locked,
                    modifier = Modifier.weight(1f).semantics { contentDescription = "Layer opacity" },
                    onValueChangeFinished = studio::commitOpacity)
                Text("${(opacity * 100).roundToInt()}%", style = MaterialTheme.typography.labelMedium)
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
internal fun ColorDialog(original: Int, dismiss: () -> Unit, title: String = "Brush color", select: (Int) -> Unit) {
    var color by rememberSaveable { mutableIntStateOf(original) }
    var hex by rememberSaveable { mutableStateOf(colorHex(original)) }
    var spectrum by rememberSaveable { mutableStateOf(true) }
    val update = { value: Int ->
        color = value
        hex = colorHex(value)
    }
    val hexValid = hex.length == 6 || hex.length == 8
    AlertDialog(
        onDismissRequest = dismiss, title = { Text(title) },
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
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(spectrum, { spectrum = true }, label = { Text("Spectrum") })
                    FilterChip(!spectrum, { spectrum = false }, label = { Text("RGB") })
                }
                if (spectrum) SpectrumPicker(color, update)
                val channels = listOf("Red" to 16, "Green" to 8, "Blue" to 0, "Alpha" to 24)
                channels.filter { !spectrum || it.second == 24 }.forEach { (name, shift) ->
                    val channel = color ushr shift and 255
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(name, Modifier.width(45.dp), style = MaterialTheme.typography.labelMedium)
                        Slider(channel.toFloat(), { value ->
                            update((color and (255 shl shift).inv()) or (value.roundToInt() shl shift))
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

@Composable
private fun SpectrumPicker(color: Int, update: (Int) -> Unit) {
    val hsv = FloatArray(3).also { android.graphics.Color.colorToHSV(color, it) }
    var hue by rememberSaveable { mutableFloatStateOf(hsv[0]) }
    LaunchedEffect(color) {
        if (hsv[1] > 0f && hsv[2] > 0f) hue = hsv[0]
    }
    val choose by rememberUpdatedState { saturation: Float, value: Float ->
        update(android.graphics.Color.HSVToColor(color ushr 24, floatArrayOf(hue, saturation, value)))
    }
    val hueColor = Color.hsv(hue, 1f, 1f)
    Canvas(Modifier.fillMaxWidth().height(112.dp).clip(MaterialTheme.shapes.small)
        .pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                choose((down.position.x / size.width).coerceIn(0f, 1f), (1f - down.position.y / size.height).coerceIn(0f, 1f))
                do {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    if (change.pressed) {
                        choose((change.position.x / size.width).coerceIn(0f, 1f),
                            (1f - change.position.y / size.height).coerceIn(0f, 1f))
                        change.consume()
                    }
                } while (change.pressed)
            }
        }.semantics { contentDescription = "Saturation and brightness" }) {
        drawRect(ColorGradient.horizontalGradient(listOf(Color.White, hueColor)))
        drawRect(ColorGradient.verticalGradient(listOf(Color.Transparent, Color.Black)))
        val cursor = Offset(size.width * hsv[1], size.height * (1f - hsv[2]))
        drawCircle(Color.Black, 7.dp.toPx(), cursor, style = androidx.compose.ui.graphics.drawscope.Stroke(3.dp.toPx()))
        drawCircle(Color.White, 7.dp.toPx(), cursor, style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()))
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Hue", style = MaterialTheme.typography.labelMedium)
        Slider(hue, { angle ->
            hue = angle
            update(android.graphics.Color.HSVToColor(color ushr 24, floatArrayOf(angle, hsv[1], hsv[2])))
        }, valueRange = 0f..359.9f, modifier = Modifier.weight(1f).semantics { contentDescription = "Hue" })
    }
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
