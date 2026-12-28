// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import android.graphics.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 35], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StudioTest {
    private val store = ProjectStore(RuntimeEnvironment.getApplication())
    private fun sketch(width: Float = 140f): Drawing {
        val stroke = Stroke(Brush(width = width), listOf(Point(500f, 500f)))
        return Drawing(title = "Test", width = 1000, height = 1000, layers = listOf(Layer(strokes = listOf(stroke))))
    }
    @Test fun transformRoundTrip() {
        for ((width, scale) in listOf(140f to 2f, 1f to .5f, 12f to 2f)) {
            val drawing = sketch(width)
            val frame = LayerTransform(drawing, drawing.layers.single())
            val layer = checkNotNull(frame.apply(frame.initial.copy(scale = scale)))
            assertEquals(width * scale, layer.strokes.single().brush.width, 0f)
            store.save(drawing.copy(layers = listOf(layer)))
            assertEquals(layer, store.load(drawing.id).layers.single())
        }
    }

    private fun bytes(id: String) = ByteArrayOutputStream().also { store.transfer.export(id, it) }.toByteArray()
    private fun bitmap(side: Int = 16) = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888).apply {
        eraseColor(Color.BLUE)
    }

    @Test fun allFormatVersionsImportAsIndependentCopies() {
        val image = bitmap()
        val text = TextLabel("Editable", Lettering.Sans, 32, Color.BLACK, true, false, false, true, Justification.Center, 100)
        val crop = Crop(CropShape.Rectangle, listOf(Point(.1f, .1f), Point(.9f, .9f)), inverted = true)
        val layers = listOf(
            sketch().layers.single(),
            Layer(image = image, placement = ImagePlacement(rotation = 90f)),
            Layer(image = image, placement = ImagePlacement(crop = crop)),
            Layer(locked = true, blend = LayerBlend.Screen),
            Layer(image = bitmap(1801)),
            Layer(text = text),
            sketch(280f).layers.single().copy(text = text),
        )
        layers.forEachIndexed { index, layer ->
            val original = sketch().copy(layers = listOf(layer))
            store.save(original)
            val data = bytes(original.id)
            DataInputStream(java.util.zip.GZIPInputStream(data.inputStream())).use {
                it.readInt()
                assertEquals(index + 1, it.readInt())
            }
            val id = store.transfer.importProject(data.inputStream())
            assertNotEquals(original.id, id)
            val loaded = store.load(id).layers.single()
            assertEquals(layer.copy(image = null), loaded.copy(image = null))
            layer.image?.let { assertTrue(it.sameAs(loaded.image)) }
            assertArrayEquals(data, bytes(id))
        }
    }

    @Test fun damagedHeaderStaysVisibleAndRecoveryDoesNotReplaceIt() {
        val drawing = sketch()
        store.save(drawing)
        store.save(drawing.copy(title = "New"), snapshot = true)
        store.save(drawing.copy(title = "Newest"))
        val file = File(RuntimeEnvironment.getApplication().filesDir, "drawings/${drawing.id}.lsk")
        file.writeText("bad")
        val summary = store.list().single { it.id == drawing.id }
        assertTrue(summary.damaged && summary.recoverable)
        val copy = store.recover(drawing.id)
        assertEquals(drawing.copy(id = copy), store.load(copy))
        assertEquals("bad", file.readText())
        store.delete(drawing.id)
        assertThrows(IOException::class.java) { store.recover(drawing.id) }
        assertEquals(copy, store.load(copy).id)
    }

    @Test fun interruptedSavePreservesOriginal() {
        val drawing = sketch()
        store.save(drawing)
        val before = bytes(drawing.id)
        assertThrows(IOException::class.java) { store.save(drawing.copy(title = "x".repeat(70000))) }
        assertArrayEquals(before, bytes(drawing.id))
    }

    @Test fun backupRoundTripAndRepeatRestore() {
        val items = listOf(sketch(), sketch(250f))
        items.forEach { store.save(it) }
        val zip = ByteArrayOutputStream()
        store.transfer.backup(items.map { it.id }, zip)
        repeat(2) {
            assertEquals(RestoreResult(2, 0), store.transfer.restore(zip.toByteArray().inputStream()))
        }
        assertEquals(6, store.list().map { it.id }.distinct().size)
        items.forEach { assertEquals(it, store.load(it.id)) }
    }

    @Test fun truncatedAndDuplicateLayerProjectsAreNotInstalled() {
        val drawing = sketch()
        store.save(drawing)
        val data = bytes(drawing.id)
        assertThrows(IOException::class.java) {
            store.transfer.importProject(data.copyOf(data.size - 5).inputStream())
        }
        store.save(drawing.copy(layers = drawing.layers + drawing.layers))
        assertThrows(IllegalArgumentException::class.java) { store.transfer.importProject(bytes(drawing.id).inputStream()) }
        assertEquals(1, store.list().size)
    }

    @Test fun mixedArchiveSkipsBadEntries() {
        val drawing = sketch()
        store.save(drawing)
        val zip = ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(zip).use {
            for (name in listOf("bad.lsk", "ignore.txt", "ok.lsk")) {
                it.putNextEntry(java.util.zip.ZipEntry(name))
                it.write(if (name == "bad.lsk") byteArrayOf(0) else bytes(drawing.id))
                it.closeEntry()
            }
        }
        assertEquals(RestoreResult(1, 2), store.transfer.restore(zip.toByteArray().inputStream()))
        assertEquals(2, store.list().size)
    }

    @Test fun thumbnailsAndEncodingInvalidateOnMutation() {
        val image = bitmap()
        val drawing = sketch().copy(layers = listOf(Layer(image = image)))
        store.save(drawing)
        val preview = store.thumbnail(drawing.id)
        assertSame(preview, store.thumbnail(drawing.id))
        assertEquals(Color.BLUE, preview.getPixel(128, 128))
        image.eraseColor(Color.RED)
        store.save(drawing)
        assertEquals(Color.RED, store.thumbnail(drawing.id).getPixel(128, 128))
    }

    @Test fun historyCountsUniquePixelsAndClearsBothDirections() {
        val first = sketch().copy(layers = listOf(Layer(image = bitmap())))
        val second = first.copy(title = "Second")
        val third = second.copy(layers = listOf(Layer(image = bitmap())))
        val history = EditHistory(1024)
        history.record(first, second)
        history.record(second, third)
        assertEquals(second, history.undo(third))
        assertTrue(history.canUndo && history.canRedo)
        assertEquals(third, history.redo(second))
        val fourth = third.copy(layers = listOf(Layer(image = bitmap())))
        history.record(third, fourth)
        assertEquals(third, history.undo(fourth))
        assertFalse(history.canUndo)
        history.clear()
        assertFalse(history.canUndo || history.canRedo)
    }

    @Test fun renderEraserAndSelection() {
        val drawing = sketch()
        val original = drawing.layers.single()
        val erase = Stroke(Brush(Tool.Eraser, Color.BLACK, 10f), listOf(Point(500f, 500f)))
        val layer = original.copy(strokes = original.strokes + erase)
        val edited = drawing.copy(layers = listOf(layer))
        val image = DrawingRenderer().bitmap(edited, 1000)
        assertEquals(Color.WHITE, image.getPixel(500, 500))
        assertNotEquals(Color.WHITE, image.getPixel(520, 500))
        val selected = magicSelection(edited, 500, 500, 0)
        assertTrue(selected.contains(500, 500))
        assertFalse(selected.contains(520, 500))
        assertFalse(selected.contains(0, 0))
    }

    private fun drain(studio: Studio) {
        val main = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
        repeat(10) {
            val latch = java.util.concurrent.CountDownLatch(1)
            StudioQueue.execute { latch.countDown() }
            assertTrue(latch.await(10, java.util.concurrent.TimeUnit.SECONDS))
            main.idle()
            if (!studio.saving && !studio.busy) return
        }
        fail("Studio did not finish")
    }

    @Test fun importCancelApplyUndoAutosaveAndClose() {
        val studio = Studio(RuntimeEnvironment.getApplication())
        drain(studio)
        studio.create(300, 300, Color.WHITE)
        val original = checkNotNull(studio.document)
        studio.stageImage(bitmap(), Point(.5f, .5f))
        studio.cancelImport()
        assertSame(original, studio.document)
        assertFalse(studio.canUndo)
        studio.stageImage(bitmap(), Point(.5f, .5f))
        val draft = checkNotNull(studio.importDraft)
        studio.applyImageEdits(ImageEdits(mapOf(draft.layerId to ImagePlacement(rotation = 90f)),
            draft.drawing.layers.map { it.id }, draft.layerId), draft)
        assertEquals(2, studio.document!!.layers.size)
        studio.undo()
        assertEquals(1, studio.document!!.layers.size)
        studio.redo()
        studio.rename("Latest")
        studio.back()
        drain(studio)
        assertNull(studio.document)
        assertFalse(studio.canUndo || studio.canRedo)
        val loaded = store.load(original.id)
        assertEquals("Latest", loaded.title)
        assertEquals(90f, loaded.layers.last().placement.rotation, 0f)
    }

    @Test fun failedAutosaveRetainsLatestEditUntilRetry() {
        val attempts = mutableListOf<Pair<String, Boolean>>()
        val replies = ArrayDeque<(Result<Unit>) -> Unit>()
        var closed = 0
        var failed = 0
        val saves = Autosave({ drawing, snapshot, reply ->
            attempts.add(drawing.title to snapshot)
            replies.addLast(reply)
        }, { failed++ }, { closed++ })
        val first = sketch()
        val last = first.copy(title = "Last")
        saves.begin()
        saves.save(first)
        saves.save(first.copy(title = "Discard intermediate"))
        saves.save(last)
        saves.leave(last)
        replies.removeFirst()(Result.success(Unit))
        assertTrue(saves.saving)
        replies.removeFirst()(Result.failure(IOException()))
        assertEquals(0, closed)
        assertEquals(1, failed)
        assertTrue(saves.failed)
        saves.leave(last)
        replies.removeFirst()(Result.success(Unit))
        assertEquals(1, closed)
        assertFalse(saves.failed)
        assertEquals(listOf("Test" to true, "Last" to false, "Last" to false), attempts)
    }

    @Test fun canceledSelectionCannotCompleteANewerRequest() {
        val selection = SelectionState()
        val old = selection.start()
        selection.clear()
        val current = selection.start()
        assertFalse(selection.finish(old))
        assertTrue(selection.busy)
        assertTrue(selection.finish(current))
        assertFalse(selection.busy)
    }

    @Test fun filePickerStreamsRoundTrip() {
        val app = RuntimeEnvironment.getApplication()
        val studio = Studio(app)
        drain(studio)
        studio.create(128, 128, Color.WHITE)
        val id = studio.document!!.id
        studio.back()
        drain(studio)
        val uri = android.net.Uri.fromFile(File(app.cacheDir, "sample.lsk"))
        studio.writeProject(uri, id)
        drain(studio)
        studio.readProjects(uri, false)
        drain(studio)
        assertEquals(2, studio.projects.size)
        val backup = android.net.Uri.fromFile(File(app.cacheDir, "sample.zip"))
        studio.writeProject(backup, null)
        drain(studio)
        studio.readProjects(backup, true)
        drain(studio)
        assertEquals(4, studio.projects.size)
    }

    @Test fun staleImportCannotReplaceNewEdits() {
        val studio = Studio(RuntimeEnvironment.getApplication())
        drain(studio)
        studio.create(128, 128, Color.WHITE)
        studio.stageImage(bitmap(), Point(.5f, .5f))
        val draft = checkNotNull(studio.importDraft)
        studio.rename("Keep me")
        studio.applyImageEdits(ImageEdits(emptyMap(), emptyList(), draft.layerId), draft)
        assertEquals("Keep me", studio.document!!.title)
        assertEquals(1, studio.document!!.layers.size)
        studio.back()
        drain(studio)
    }
}
