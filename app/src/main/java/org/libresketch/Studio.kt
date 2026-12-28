// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.Region
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel

internal enum class Appearance { System, Light, Dark }

internal class Studio(app: Application) : AndroidViewModel(app) {
    private val store = ProjectStore(app)
    private val preferences = app.getSharedPreferences("studio", 0)
    private val main = Handler(Looper.getMainLooper())
    private val history = EditHistory()
    private val selection = SelectionState()
    private val autosave = Autosave(
        write = { drawing, snapshot, complete -> runIo({ store.save(drawing, snapshot) }, complete = complete) },
        onFailure = { message = "Couldn’t save this drawing." },
        onClose = ::close,
    )

    var projects by mutableStateOf(emptyList<ProjectSummary>())
        private set
    var document by mutableStateOf<Drawing?>(null)
        private set
    var brush by mutableStateOf(Brush())
    var recentColors by mutableStateOf(
        preferences.getString("recent_colors", null)?.split(',').orEmpty().mapNotNull(String::toIntOrNull)
    )
        private set
    var historyTaps by mutableStateOf(preferences.getBoolean("history_taps", false))
        private set
    var canvasRotation by mutableStateOf(preferences.getBoolean("canvas_rotation", true))
        private set
    var photoDraft by mutableStateOf<Drawing?>(null)
        private set
    var opacityPreview by mutableStateOf<Pair<String, Float>?>(null)
        private set
    var importDraft by mutableStateOf<PlacementDraft?>(null)
        private set
    var exportFolder by mutableStateOf(preferences.getString("export_folder", null)?.let(Uri::parse))
        private set
    var exportFolderName by mutableStateOf(preferences.getString("export_folder_name", null))
        private set
    var changingExportFolder by mutableStateOf(false)
        private set
    var activeLayer by mutableStateOf("")
        private set
    var appearance by mutableStateOf(Appearance.entries.firstOrNull {
        it.name == preferences.getString("appearance", null)
    } ?: Appearance.System)
        private set
    var message by mutableStateOf<String?>(null)
    var busy by mutableStateOf(true)
        private set
    val saving get() = autosave.saving
    val saveFailed get() = autosave.failed
    var mergingLayers by mutableStateOf(false)
        private set
    val pixelSelection get() = selection.region
    val selectionBusy get() = selection.busy
    val selectionDraft get() = selection.draft

    val canUndo: Boolean get() = history.canUndo
    val canRedo: Boolean get() = history.canRedo

    init {
        refresh()
    }

    fun theme(value: Appearance) {
        appearance = value
        preferences.edit().putString("appearance", value.name).apply()
    }

    fun setHistoryTapPreference(enabled: Boolean) {
        historyTaps = enabled
        preferences.edit().putBoolean("history_taps", enabled).apply()
    }

    fun setCanvasRotationPreference(enabled: Boolean) {
        canvasRotation = enabled
        preferences.edit().putBoolean("canvas_rotation", enabled).apply()
    }

    fun selectColor(color: Int) {
        val tool = if (brush.tool == Tool.Eraser) Tool.Pen else brush.tool
        brush = brush.copy(tool = tool, color = color)
        recentColors = (listOf(color) + recentColors.filter { it != color }).take(8)
        preferences.edit().putString("recent_colors", recentColors.joinToString(",")).apply()
    }

    fun changeExportFolder(folder: Uri?) {
        val previous = exportFolder
        if (changingExportFolder || (folder == null && previous == null)) return
        changingExportFolder = true
        runIo({
            val resolver = getApplication<Application>().contentResolver
            if (folder != null) resolver.takePersistableUriPermission(folder, folderAccess)
            val label = folder?.let { store.folderName(it) }
            check(preferences.edit().putString("export_folder", folder?.toString())
                .putString("export_folder_name", label).commit())
            // The shared queue lets exports captured with the old folder finish first.
            if (previous != null && previous != folder) {
                runCatching { resolver.releasePersistableUriPermission(previous, folderAccess) }
            }
            label
        }) { result ->
            changingExportFolder = false
            result.onSuccess { label ->
                exportFolder = folder
                exportFolderName = label
            }.onFailure {
                message = "LibreSketch couldn’t save that export location."
            }
        }
    }

    fun create(width: Int, height: Int, paper: Int) {
        if (busy || document != null) return
        require(validCanvasSize(width, height))
        val drawing = Drawing(title = nextTitle(), width = width, height = height, paper = paper)
        show(drawing)
        autosave.save(drawing)
    }

    fun preparePhoto(uri: Uri, cleanup: () -> Unit = {}) {
        if (busy || document != null) {
            cleanup()
            return
        }
        busy = true
        runIo({
            try { store.importImage(uri) } finally { cleanup() }
        }) { result ->
            busy = false
            result.onSuccess { image ->
                photoDraft = Drawing(title = nextTitle(), width = image.width, height = image.height,
                    layers = listOf(Layer(name = "Photo", image = image)))
            }.onFailure { message = "Couldn’t read this photo." }
        }
    }

    fun cancelPhoto() {
        photoDraft = null
    }

    fun createFromPhoto(placement: ImagePlacement) {
        val draft = photoDraft ?: return
        val source = draft.layers.single().image ?: return
        if (busy || document != null) return
        busy = true
        runIo({
            val box = placement.crop?.bounds() ?: RectF(0f, 0f, 1f, 1f)
            val left = (source.width * box.left).toInt().coerceIn(0, source.width - 1)
            val top = (source.height * box.top).toInt().coerceIn(0, source.height - 1)
            val right = kotlin.math.ceil(source.width * box.right).toInt().coerceIn(left + 1, source.width)
            val bottom = kotlin.math.ceil(source.height * box.bottom).toInt().coerceIn(top + 1, source.height)
            val rotation = Matrix().apply { setRotate(placement.rotation) }
            val image = Bitmap.createBitmap(source, left, top, right - left, bottom - top, rotation, true)
            draft.copy(width = image.width, height = image.height,
                layers = listOf(draft.layers.single().copy(image = image, locked = true), Layer()))
        }) { result ->
            busy = false
            if (photoDraft?.id != draft.id) return@runIo
            result.onSuccess {
                photoDraft = null
                show(it)
                autosave.save(it)
            }.onFailure { message = "Couldn’t crop this photo." }
        }
    }

    fun open(id: String) {
        if (busy || document != null) return
        busy = true
        runIo({ store.load(id) }) { result ->
            busy = false
            result.onSuccess(::show).onFailure {
                projects = projects.map { if (it.id == id) it.copy(damaged = true) else it }
                message = "Couldn’t open this drawing. Check its menu for recovery or export."
            }
        }
    }

    fun back() {
        document?.let(autosave::leave)
    }

    fun retrySave() {
        document?.let(autosave::save)
    }

    private fun transfer(failure: String, operation: () -> String) {
        if (busy || document != null) return
        busy = true
        runIo(operation) { result ->
            message = result.getOrElse { failure }
            refresh() // A restore can succeed for some entries before the provider disconnects.
        }
    }

    fun writeProject(uri: Uri, id: String?) {
        val ids = projects.map { it.id }
        transfer("Couldn’t finish writing the file. Discard the incomplete copy.") {
            val resolver = getApplication<Application>().contentResolver
            checkNotNull(resolver.openOutputStream(uri, "wt")).use { output ->
                if (id == null) store.transfer.backup(ids, output) else store.transfer.export(id, output)
            }
            if (id == null) "Backed up ${ids.size} drawings." else "Project exported."
        }
    }

    fun readProjects(uri: Uri, backup: Boolean) {
        transfer(if (backup) "Restore interrupted. Check the library for restored copies."
            else "Couldn’t import this project. Check its format and size.") {
            val resolver = getApplication<Application>().contentResolver
            checkNotNull(resolver.openInputStream(uri)).use { input ->
                if (backup) {
                    val result = store.transfer.restore(input)
                    "Restored ${result.restored} drawings. Skipped ${result.skipped}."
                } else {
                    store.transfer.importProject(input)
                    "Imported a new copy."
                }
            }
        }
    }

    fun recover(id: String) = transfer("Couldn’t recover the previous version.") {
        store.recover(id)
        "Recovered the previous version as a new drawing."
    }

    fun delete(project: ProjectSummary) {
        if (busy) return
        busy = true
        runIo({ store.delete(project.id); store.list() }) { result ->
            busy = false
            result.onSuccess { projects = it }.onFailure { message = "Couldn’t delete this drawing." }
        }
    }

    fun thumbnail(id: String, complete: (Bitmap?) -> Unit) {
        runIo({ store.thumbnail(id) }, preview = true) { complete(it.getOrNull()) }
    }

    fun preview(id: String, complete: (Bitmap?) -> Unit) {
        runIo({ store.preview(id) }, preview = true) { complete(it.getOrNull()) }
    }

    fun previewDrawing(drawing: Drawing, complete: (Bitmap?) -> Unit) {
        runIo({ DrawingRenderer().bitmap(drawing, 1600) }, preview = true) { complete(it.getOrNull()) }
    }

    fun previewLayer(drawing: Drawing, layer: Layer, complete: (Bitmap?) -> Unit) {
        val content = layer.copy(visible = true, opacity = 1f, blend = LayerBlend.Normal)
        runIo({ DrawingRenderer().bitmap(drawing.copy(paper = Color.TRANSPARENT, layers = listOf(content)), 88) }, preview = true) {
            complete(it.getOrNull())
        }
    }

    fun duplicateProject(project: ProjectSummary) {
        if (busy) return
        busy = true
        runIo({
            val original = store.load(project.id)
            store.save(original.copy(id = newId(), title = "${original.title.take(75)} copy",
                modified = System.currentTimeMillis()))
            store.list()
        }) { result ->
            busy = false
            result.onSuccess { projects = it }.onFailure { message = "Couldn’t duplicate this drawing." }
        }
    }

    fun rename(title: String) = edit { it.copy(title = title.trim().take(80).ifBlank { it.title }) }

    fun renameProject(project: ProjectSummary, title: String) {
        val name = title.trim().take(80)
        if (busy || name.isBlank() || name == project.title) return
        busy = true
        runIo({
            val drawing = store.load(project.id)
            store.save(drawing.copy(title = name, modified = System.currentTimeMillis()), snapshot = true)
            store.list()
        }) { result ->
            busy = false
            result.onSuccess { projects = it }.onFailure { message = "Couldn’t rename this drawing." }
        }
    }

    fun stroke(stroke: Stroke) {
        val drawing = document ?: return
        val layer = drawing.layers.firstOrNull { it.id == activeLayer && it.visible && !it.locked } ?: return
        val pointCount = drawing.layers.sumOf { entry -> entry.strokes.sumOf { it.points.size } }
        if (stroke.points.size !in 1..ProjectStore.MAX_STROKE_POINTS ||
            layer.strokes.size >= ProjectStore.MAX_LAYER_STROKES ||
            pointCount + stroke.points.size > ProjectStore.MAX_PROJECT_POINTS) {
            message = "This drawing has reached its stroke limit."
            return
        }
        changeLayer(layer.id) { it.copy(strokes = it.strokes + stroke) }
    }

    fun selectLayer(id: String) {
        opacityPreview = null
        activeLayer = id
    }

    fun toggleVisibility(id: String) = changeLayer(id) { it.copy(visible = !it.visible) }
    fun toggleLock(id: String) = changeLayer(id) { it.copy(locked = !it.locked) }
    fun blend(id: String, blend: LayerBlend) = changeLayer(id) { if (it.locked) it else it.copy(blend = blend) }
    fun renameLayer(id: String, name: String) = changeLayer(id) { it.copy(name = name) }

    fun previewOpacity(id: String, value: Float) {
        opacityPreview = id to value
    }

    fun cancelOpacityPreview() {
        opacityPreview = null
    }

    fun commitOpacity() {
        val (id, value) = opacityPreview ?: return
        opacityPreview = null
        changeLayer(id) { if (it.locked) it else it.copy(opacity = value) }
    }

    fun applyLayerTransform(frame: LayerTransform, updated: Layer) {
        if (document !== frame.drawing || activeLayer != updated.id || frame.layer.locked) return
        changeLayer(updated.id) { updated }
    }

    fun applyImageEdits(edits: ImageEdits, draft: PlacementDraft? = null) {
        if (draft != null) {
            importDraft = null
            if (draft.original !== document) {
                message = "The drawing changed. Import the image again."
                return
            }
        }
        val drawing = draft?.drawing ?: document ?: return
        val layers = drawing.layers.associateBy { it.id }
        val order = edits.order.takeIf { it.size == layers.size && it.toSet() == layers.keys }
            ?: drawing.layers.map { it.id }
        edit {
            drawing.copy(layers = order.map { id ->
                val layer = layers.getValue(id)
                val placement = edits.placements[id]
                if (placement != null && layer.image != null && !layer.locked) layer.copy(placement = placement)
                else layer
            })
        }
        if (edits.activeLayer in layers) selectLayer(edits.activeLayer)
    }

    fun selectPixels(region: Region, mode: SelectionCombine) = selection.combine(region, mode)

    fun selectMatchingPixels(point: Point, tolerance: Int, mode: SelectionCombine) {
        val drawing = document ?: return
        if (selectionBusy) return
        val request = selection.start()
        runIo({ magicSelection(drawing, point.x.toInt(), point.y.toInt(), tolerance) }) { result ->
            if (!selection.finish(request) || document !== drawing) return@runIo
            result.onSuccess { selectPixels(it, mode) }.onFailure { message = "Couldn’t select matching pixels." }
        }
    }

    fun invertSelection() {
        document?.let(selection::invert)
    }

    fun clearSelection() = selection.clear()

    fun prepareSelectionEdit(action: SelectionAction) {
        val drawing = document ?: return
        val selected = pixelSelection ?: return
        val layer = drawing.layers.firstOrNull { it.id == activeLayer && it.hasSelectablePixels } ?: return
        if (selectionBusy || (action != SelectionAction.Clear && drawing.layers.size >= MAX_LAYERS) ||
            (action != SelectionAction.Duplicate && layer.locked)) return
        val request = selection.start()
        runIo({ editSelectedPixels(drawing, layer, selected, action) }) { result ->
            if (!selection.finish(request) || document !== drawing || activeLayer != layer.id) return@runIo
            result.onSuccess { edited ->
                when {
                    edited == null -> message = "The selection contains no pixels on the active layer."
                    edited.newLayerId == null -> {
                        edit { edited.drawing }
                        clearSelection()
                    }
                    else -> selection.draft = PlacementDraft(drawing, edited.drawing, edited.newLayerId)
                }
            }.onFailure { message = "Couldn’t edit the selected pixels." }
        }
    }

    fun cancelSelectionPlacement() {
        selection.draft = null
    }

    fun applySelectionPlacement(edits: ImageEdits): Boolean {
        val draft = selectionDraft ?: return false
        if (document !== draft.original) {
            selection.draft = null
            message = "The drawing changed. Try placing the selection again."
            return false
        }
        edit {
            draft.drawing.copy(layers = draft.drawing.layers.map { layer ->
                if (layer.id == draft.layerId) layer.copy(placement = edits.placements.getValue(layer.id)) else layer
            })
        }
        selectLayer(draft.layerId)
        clearSelection()
        return true
    }

    fun addLayer(): String? {
        val drawing = document ?: return null
        if (drawing.layers.size >= MAX_LAYERS) {
            message = "A drawing can have up to $MAX_LAYERS layers."
            return null
        }
        val index = (1..MAX_LAYERS).first { n -> drawing.layers.none { it.name == "Layer $n" } }
        val layer = Layer(name = "Layer $index")
        edit { it.insertAbove(activeLayer, layer) }
        selectLayer(layer.id)
        return layer.id
    }

    fun applyText(layer: Layer) {
        val drawing = document ?: return
        val existing = drawing.layers.firstOrNull { it.id == layer.id }
        if (existing != null) {
            if (existing.locked || existing.text == null) return
            changeLayer(layer.id) { it.copy(text = layer.text) }
        } else {
            if (drawing.layers.size >= MAX_LAYERS) return
            edit { it.insertAbove(activeLayer, layer) }
        }
        selectLayer(layer.id)
    }

    fun duplicateLayer(id: String) {
        val drawing = document ?: return
        val index = drawing.layers.indexOfFirst { it.id == id }
        if (index < 0 || drawing.layers.size >= MAX_LAYERS) return
        val layer = drawing.layers[index]
        val points = drawing.layers.sumOf { entry -> entry.strokes.sumOf { it.points.size } }
        if (points + layer.strokes.sumOf { it.points.size } > ProjectStore.MAX_PROJECT_POINTS) {
            message = "Duplicating this layer would exceed the drawing’s stroke limit."
            return
        }
        val copy = layer.copy(id = newId(), name = "${layer.name.take(75)} copy", locked = false)
        edit { it.copy(layers = it.layers.toMutableList().apply { add(index + 1, copy) }) }
        selectLayer(copy.id)
    }

    fun moveLayer(id: String, offset: Int) = edit { drawing ->
        val index = drawing.layers.indexOfFirst { it.id == id }
        if (index < 0 || drawing.layers[index].locked || index + offset !in drawing.layers.indices) drawing
        else drawing.copy(layers = drawing.layers.toMutableList().apply { add(index + offset, removeAt(index)) })
    }

    fun mergeDown(id: String) {
        val drawing = document ?: return
        val destination = mergeDestination(drawing.layers, id) ?: return
        val source = drawing.layers.first { it.id == id }
        if (mergingLayers) return
        mergingLayers = true
        runIo({
            val pair = drawing.copy(paper = Color.TRANSPARENT, layers = listOf(destination, source))
            DrawingRenderer().bitmap(pair, maxOf(drawing.width, drawing.height))
        }) { result ->
            mergingLayers = false
            if (document !== drawing) {
                if (document?.id == drawing.id) message = "The drawing changed. Try merging again."
                return@runIo
            }
            result.onSuccess { bitmap ->
                val merged = destination.copy(image = bitmap, text = null, strokes = emptyList(), placement = ImagePlacement(),
                    opacity = 1f)
                edit { it.copy(layers = it.layers.mapNotNull { layer ->
                    when (layer.id) {
                        id -> null
                        destination.id -> merged
                        else -> layer
                    }
                }) }
                selectLayer(destination.id)
            }.onFailure { message = "Couldn’t merge these layers." }
        }
    }

    fun removeLayer(id: String) = edit { drawing ->
        if (drawing.layers.size == 1) drawing else drawing.copy(layers = drawing.layers.filterNot { it.id == id && !it.locked })
    }

    fun clearLayer(id: String = activeLayer) = changeLayer(id) {
        if (it.locked) it else it.copy(strokes = emptyList(), image = null, text = null, placement = ImagePlacement())
    }

    fun undo() {
        opacityPreview = null
        val current = document ?: return
        history.undo(current)?.let(::publish)
    }

    fun redo() {
        opacityPreview = null
        val current = document ?: return
        history.redo(current)?.let(::publish)
    }

    fun importImage(uri: Uri, center: Point) {
        val original = document ?: return
        runIo({ store.importImage(uri) }) { result ->
            if (document !== original) {
                if (document?.id == original.id) message = "The drawing changed. Import the image again."
                return@runIo
            }
            result.onSuccess { stageImage(it, center) }.onFailure { message = "Couldn’t read this image." }
        }
    }

    fun stageImage(image: Bitmap, center: Point) {
        val drawing = document ?: return
        if (drawing.layers.size >= MAX_LAYERS) {
            message = "A drawing can have up to $MAX_LAYERS layers."
            return
        }
        val layer = Layer(name = "Imported image", image = image,
            placement = ImagePlacement(centerX = center.x, centerY = center.y, scale = 0.85f))
        importDraft = PlacementDraft(drawing, drawing.insertAbove(activeLayer, layer), layer.id)
    }

    fun cancelImport() {
        importDraft = null
    }

    fun exportPng(id: String) {
        if (changingExportFolder) {
            message = "The export folder is still being updated."
            return
        }
        val active = document?.takeIf { it.id == id }
        val folder = exportFolder
        val destination = exportFolderName ?: "Pictures"
        runIo({ store.exportPng(active ?: store.load(id), folder) }) { result ->
            message = when {
                result.isSuccess -> "PNG saved to $destination."
                folder != null -> "Couldn’t save the PNG. Check the export folder in Settings."
                else -> "Couldn’t save the PNG to Pictures."
            }
        }
    }

    private fun edit(change: (Drawing) -> Drawing) {
        val current = document ?: return
        val updated = change(current)
        if (updated == current) return
        history.record(current, updated)
        publish(updated)
    }

    private fun changeLayer(id: String, change: (Layer) -> Layer) =
        edit { drawing -> drawing.copy(layers = drawing.layers.map { if (it.id == id) change(it) else it }) }

    private fun publish(drawing: Drawing) {
        if (drawing.layers.none { it.id == activeLayer }) activeLayer = drawing.layers.last().id
        val updated = drawing.copy(modified = System.currentTimeMillis())
        document = updated
        autosave.save(updated)
    }

    private fun show(drawing: Drawing) {
        history.clear()
        autosave.begin()
        clearSelection()
        opacityPreview = null
        importDraft = null
        document = drawing
        activeLayer = drawing.layers.last().id
        brush = Brush(color = if (Color.luminance(drawing.paper) < 0.15f) Color.WHITE else Brush().color)
    }

    private fun close() {
        clearSelection()
        opacityPreview = null
        importDraft = null
        history.clear()
        StudioQueue.execute { store.releaseImages() }
        document = null
        refresh()
    }

    private fun refresh() {
        busy = true
        runIo(store::list) { result ->
            busy = false
            result.onSuccess { projects = it }.onFailure { message = "Couldn’t read the drawing library." }
        }
    }

    private fun <T> runIo(work: () -> T, preview: Boolean = false, complete: (Result<T>) -> Unit) {
        StudioQueue.execute(preview) {
            val result = runCatching(work)
            main.post { complete(result) }
        }
    }
}

private val folderAccess = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

private fun nextTitle() = "${drawingAdjectives.random()} ${drawingSubjects.random()} ${(10..99).random()}"

internal fun mergeDestination(layers: List<Layer>, id: String): Layer? {
    val index = layers.indexOfFirst { it.id == id }
    if (index < 1) return null
    val layer = layers[index]
    if (layer.locked || !layer.visible || layer.opacity <= 0f || layer.blend != LayerBlend.Normal ||
        layer.image == null && layer.text == null && layer.strokes.isEmpty()) return null
    val below = layers.subList(0, index).lastOrNull { it.visible } ?: return null
    return below.takeIf { !it.locked && it.blend == LayerBlend.Normal }
}

private val drawingAdjectives = listOf("Quiet", "Amber", "Silver", "Soft", "Hidden", "Golden", "Violet", "Misty")
private val drawingSubjects = listOf("Fern", "Dawn", "Breeze", "Garden", "Tide", "Orchard", "Comet", "Meadow")
