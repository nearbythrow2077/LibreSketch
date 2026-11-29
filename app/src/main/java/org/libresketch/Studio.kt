// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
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
    var historyTaps by mutableStateOf(preferences.getBoolean("history_taps", true))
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
        val title = "${drawingAdjectives.random()} ${drawingSubjects.random()} ${(10..99).random()}"
        val drawing = Drawing(title = title, width = width, height = height, paper = paper)
        show(drawing)
        save(drawing)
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
        val layer = drawing.layers.firstOrNull { it.id == activeLayer && it.visible } ?: return
        val pointCount = drawing.layers.sumOf { entry -> entry.strokes.sumOf { it.points.size } }
        if (layer.strokes.size >= ProjectStore.MAX_LAYER_STROKES ||
            pointCount + stroke.points.size > ProjectStore.MAX_PROJECT_POINTS) {
            message = "This drawing has reached its stroke limit."
            return
        }
        changeLayer(layer.id) { it.copy(strokes = it.strokes + stroke) }
    }

    fun selectLayer(id: String) { activeLayer = id }
    fun toggleVisibility(id: String) = changeLayer(id) { it.copy(visible = !it.visible) }
    fun opacity(id: String, value: Float) = changeLayer(id) { it.copy(opacity = value) }
    fun renameLayer(id: String, name: String) = changeLayer(id) { it.copy(name = name) }

    fun placeImage(id: String, placement: ImagePlacement) =
        changeLayer(id) { if (it.image != null) it.copy(placement = placement) else it }

    fun addLayer(image: Bitmap? = null) {
        val drawing = document ?: return
        if (drawing.layers.size >= MAX_LAYERS) {
            message = "A drawing can have up to $MAX_LAYERS layers."
            return
        }
        val index = (1..MAX_LAYERS).first { n -> drawing.layers.none { it.name == "Layer $n" } }
        val layer = Layer(name = if (image == null) "Layer $index" else "Imported image", image = image)
        edit { it.copy(layers = it.layers + layer) }
        activeLayer = layer.id
    }

    fun moveLayer(id: String, offset: Int) = edit { drawing ->
        val index = drawing.layers.indexOfFirst { it.id == id }
        if (index < 0 || index + offset !in drawing.layers.indices) drawing
        else drawing.copy(layers = drawing.layers.toMutableList().apply { add(index + offset, removeAt(index)) })
    }

    fun removeLayer(id: String) = edit { drawing ->
        if (drawing.layers.size == 1) drawing else drawing.copy(layers = drawing.layers.filterNot { it.id == id })
    }

    fun clearLayer() = changeLayer(activeLayer) {
        it.copy(strokes = emptyList(), image = null, placement = ImagePlacement())
    }

    fun undo() {
        val current = document ?: return
        val previous = undo.removeLastOrNull() ?: return
        redo.addLast(current)
        publish(previous)
    }

    fun redo() {
        val current = document ?: return
        val next = redo.removeLastOrNull() ?: return
        undo.addLast(current)
        publish(next)
    }

    fun importImage(uri: Uri) {
        val id = document?.id ?: return
        runIo({ store.importImage(uri) }) { result ->
            if (document?.id != id) return@runIo
            result.onSuccess { addLayer(it) }.onFailure { message = "Couldn’t read this image." }
        }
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
        returnToGallery = false
        saveFailed = false
        document = drawing
        activeLayer = drawing.layers.last().id
        brush = Brush(color = if (Color.luminance(drawing.paper) < 0.15f) Color.WHITE else Brush().color)
    }

    private fun close() {
        returnToGallery = false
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

private val drawingAdjectives = listOf("Quiet", "Amber", "Silver", "Soft", "Hidden", "Golden", "Violet", "Misty")
private val drawingSubjects = listOf("Fern", "Dawn", "Breeze", "Garden", "Tide", "Orchard", "Comet", "Meadow")
