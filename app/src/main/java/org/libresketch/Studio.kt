// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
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
    private val undo = ArrayDeque<Drawing>()
    private val redo = ArrayDeque<Drawing>()
    private var pendingSave: Drawing? = null
    private var returnToGallery = false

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
    var imageToPlace by mutableStateOf<String?>(null)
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
    var saving by mutableStateOf(false)
        private set
    var saveFailed by mutableStateOf(false)
        private set

    val canUndo: Boolean get() = undo.isNotEmpty()
    val canRedo: Boolean get() = redo.isNotEmpty()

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
        save(drawing)
    }

    fun preparePhoto(uri: Uri) {
        if (busy || document != null) return
        busy = true
        runIo({ store.importImage(uri) }) { result ->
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

    fun createFromPhoto(crop: Crop?) {
        val draft = photoDraft ?: return
        val source = draft.layers.single().image ?: return
        if (busy || document != null) return
        busy = true
        runIo({
            val box = crop?.bounds() ?: RectF(0f, 0f, 1f, 1f)
            val left = (source.width * box.left).toInt().coerceIn(0, source.width - 1)
            val top = (source.height * box.top).toInt().coerceIn(0, source.height - 1)
            val right = kotlin.math.ceil(source.width * box.right).toInt().coerceIn(left + 1, source.width)
            val bottom = kotlin.math.ceil(source.height * box.bottom).toInt().coerceIn(top + 1, source.height)
            val image = Bitmap.createBitmap(source, left, top, right - left, bottom - top)
            draft.copy(width = image.width, height = image.height,
                layers = listOf(draft.layers.single().copy(image = image, locked = true), Layer()))
        }) { result ->
            busy = false
            if (photoDraft?.id != draft.id) return@runIo
            result.onSuccess {
                photoDraft = null
                show(it)
                save(it)
            }.onFailure { message = "Couldn’t crop this photo." }
        }
    }

    fun open(id: String) {
        if (busy || document != null) return
        busy = true
        runIo({ store.load(id) }) { result ->
            busy = false
            result.onSuccess(::show).onFailure { message = "Couldn’t open this drawing." }
        }
    }

    fun back() {
        if (saving || saveFailed) {
            returnToGallery = true
            if (saveFailed) retrySave()
        } else {
            close()
        }
    }

    fun retrySave() {
        document?.let(::save)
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
        runIo({ store.thumbnail(id) }) { complete(it.getOrNull()) }
    }

    fun preview(id: String, complete: (Bitmap?) -> Unit) {
        runIo({ store.preview(id) }) { complete(it.getOrNull()) }
    }

    fun previewDrawing(drawing: Drawing, complete: (Bitmap?) -> Unit) {
        runIo({ DrawingRenderer().bitmap(drawing, 1600) }) { complete(it.getOrNull()) }
    }

    fun previewLayer(drawing: Drawing, layer: Layer, complete: (Bitmap?) -> Unit) {
        val content = layer.copy(visible = true, opacity = 1f, blend = LayerBlend.Normal)
        runIo({ DrawingRenderer().bitmap(drawing.copy(paper = Color.TRANSPARENT, layers = listOf(content)), 88) }) {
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
            store.save(drawing.copy(title = name, modified = System.currentTimeMillis()))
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
        if (layer.strokes.size >= ProjectStore.MAX_LAYER_STROKES ||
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

    fun placeImage(id: String, placement: ImagePlacement) =
        changeLayer(id) { if (it.image != null && !it.locked) it.copy(placement = placement) else it }

    fun addLayer(image: Bitmap? = null, placement: ImagePlacement = ImagePlacement()): String? {
        val drawing = document ?: return null
        if (drawing.layers.size >= MAX_LAYERS) {
            message = "A drawing can have up to $MAX_LAYERS layers."
            return null
        }
        val index = (1..MAX_LAYERS).first { n -> drawing.layers.none { it.name == "Layer $n" } }
        val layer = Layer(name = if (image == null) "Layer $index" else "Imported image",
            image = image, placement = placement)
        val above = drawing.layers.indexOfFirst { it.id == activeLayer }.let { if (it < 0) drawing.layers.size else it + 1 }
        edit { it.copy(layers = it.layers.toMutableList().apply { add(above, layer) }) }
        selectLayer(layer.id)
        return layer.id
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

    fun removeLayer(id: String) = edit { drawing ->
        if (drawing.layers.size == 1) drawing else drawing.copy(layers = drawing.layers.filterNot { it.id == id && !it.locked })
    }

    fun clearLayer(id: String = activeLayer) = changeLayer(id) {
        if (it.locked) it else it.copy(strokes = emptyList(), image = null, placement = ImagePlacement())
    }

    fun undo() {
        opacityPreview = null
        val current = document ?: return
        val previous = undo.removeLastOrNull() ?: return
        redo.addLast(current)
        publish(previous)
    }

    fun redo() {
        opacityPreview = null
        val current = document ?: return
        val next = redo.removeLastOrNull() ?: return
        undo.addLast(current)
        publish(next)
    }

    fun importImage(uri: Uri, center: Point) {
        val id = document?.id ?: return
        runIo({ store.importImage(uri) }) { result ->
            if (document?.id != id) return@runIo
            result.onSuccess { image ->
                imageToPlace = addLayer(image, ImagePlacement(centerX = center.x, centerY = center.y, scale = 0.85f))
            }.onFailure { message = "Couldn’t read this image." }
        }
    }

    fun placeImportedImage() {
        imageToPlace = null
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
        if (undo.size == 48) undo.removeFirst()
        undo.addLast(current)
        redo.clear()
        publish(updated)
    }

    private fun changeLayer(id: String, change: (Layer) -> Layer) =
        edit { drawing -> drawing.copy(layers = drawing.layers.map { if (it.id == id) change(it) else it }) }

    private fun publish(drawing: Drawing) {
        if (drawing.layers.none { it.id == activeLayer }) activeLayer = drawing.layers.last().id
        val updated = drawing.copy(modified = System.currentTimeMillis())
        document = updated
        save(updated)
    }

    private fun save(drawing: Drawing) {
        if (saving) {
            pendingSave = drawing
            return
        }
        saving = true
        saveFailed = false
        runIo({ store.save(drawing) }) { result ->
            saving = false
            val latest = pendingSave
            pendingSave = null
            if (latest != null) {
                save(latest)
                return@runIo
            }
            saveFailed = result.isFailure
            if (saveFailed) {
                returnToGallery = false
                message = "Couldn’t save this drawing."
            } else if (returnToGallery) close()
        }
    }

    private fun show(drawing: Drawing) {
        undo.clear()
        redo.clear()
        opacityPreview = null
        imageToPlace = null
        returnToGallery = false
        saveFailed = false
        document = drawing
        activeLayer = drawing.layers.last().id
        brush = Brush(color = if (Color.luminance(drawing.paper) < 0.15f) Color.WHITE else Brush().color)
    }

    private fun close() {
        returnToGallery = false
        opacityPreview = null
        imageToPlace = null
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

    private fun <T> runIo(work: () -> T, complete: (Result<T>) -> Unit) {
        ProjectStore.executor.execute {
            val result = runCatching(work)
            main.post { complete(result) }
        }
    }
}

private val folderAccess = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

private fun nextTitle() = "${drawingAdjectives.random()} ${drawingSubjects.random()} ${(10..99).random()}"

private val drawingAdjectives = listOf("Quiet", "Amber", "Silver", "Soft", "Hidden", "Golden", "Violet", "Misty")
private val drawingSubjects = listOf("Fern", "Dawn", "Breeze", "Garden", "Tide", "Orchard", "Comet", "Meadow")
