// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import android.content.Context
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.AtomicFile
import androidx.annotation.RequiresApi
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.Executors
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

internal data class ProjectSummary(
    val id: String, val title: String, val modified: Long, val width: Int, val height: Int,
)

internal class ProjectStore(private val context: Context) {
    private val projects = File(context.filesDir, "drawings").apply { mkdirs() }

    fun list(): List<ProjectSummary> = projects.listFiles().orEmpty().asSequence()
        .mapNotNull { file ->
            val name = file.name.removeSuffix(".bak")
            if (name.endsWith(EXTENSION)) name.removeSuffix(EXTENSION) else null
        }
        .distinct()
        .mapNotNull { id -> runCatching { read(id) { header(id, it).summary } }.getOrNull() }
        .sortedByDescending { it.modified }.toList()

    fun load(id: String): Drawing = read(id) { input ->
        val (summary, version) = header(id, input)
        val paper = input.readInt()
        var remainingPoints = MAX_PROJECT_POINTS
        val layers = List(input.readInt().bounded(1, MAX_LAYERS)) {
            val layerId = input.readUTF().also { UUID.fromString(it) }
            val name = input.readUTF()
            val visible = input.readBoolean()
            val opacity = input.readFloat().also { require(it in 0f..1f) }
            val text = if (version >= TEXT_VERSION && input.readBoolean()) {
                TextLabel(
                    input.readUTF(), Lettering.valueOf(input.readUTF()), input.readInt(), input.readInt(),
                    input.readBoolean(), input.readBoolean(), input.readBoolean(), input.readBoolean(),
                    Justification.valueOf(input.readUTF()), input.readInt(),
                )
            } else null
            val imageLimit = if (version >= FULL_SIZE_IMAGE_VERSION) MAX_FULL_SIZE_IMAGE_BYTES else MAX_IMAGE_BYTES
            val bytes = input.readInt().bounded(0, imageLimit)
            val bitmap = if (bytes == 0) null else decodeImage(ByteArray(bytes).also(input::readFully), version)
            val placement = if (version >= 2 && input.readBoolean()) {
                require(bitmap != null || text != null)
                readPlacement(input, version)
            } else ImagePlacement()
            val locked = version >= 4 && input.readBoolean()
            val blend = if (version >= 4) LayerBlend.entries[input.readUnsignedByte().bounded(0, LayerBlend.entries.lastIndex)]
            else LayerBlend.Normal
            val strokes = List(input.readInt().bounded(0, MAX_LAYER_STROKES)) {
                val tool = Tool.entries[input.readUnsignedByte().bounded(0, Tool.entries.lastIndex)]
                val brush = Brush(tool, input.readInt(), input.readFloat().also { require(it in 1f..200f) })
                val count = input.readInt().bounded(1, minOf(100_000, remainingPoints))
                remainingPoints -= count
                Stroke(brush, List(count) {
                    Point(input.readFloat().finite(), input.readFloat().finite(),
                        input.readFloat().also { require(it in 0.15f..1f) })
                })
            }
            Layer(layerId, name, visible, opacity, bitmap, strokes, placement, locked, blend, text)
        }
        require(input.read() == -1)
        Drawing(id, summary.title, summary.modified, summary.width, summary.height, paper, layers)
    }

    fun save(drawing: Drawing) {
        val file = project(drawing.id)
        val target = file.startWrite()
        try {
            val borrowed = object : FilterOutputStream(target) {
                override fun write(bytes: ByteArray, offset: Int, length: Int) = target.write(bytes, offset, length)
                override fun close() = flush()
            }
            DataOutputStream(GZIPOutputStream(borrowed)).use { writeDrawing(drawing, it) }
            file.finishWrite(target)
        } catch (failure: Throwable) {
            file.failWrite(target)
            throw failure
        }
    }

    private fun writeDrawing(drawing: Drawing, output: DataOutputStream) {
        val imagePlacements = drawing.layers.filter { it.image != null }.map { it.placement }
        val version = when {
            drawing.layers.any { it.text != null } -> TEXT_VERSION
            drawing.layers.any { it.image?.let { image -> maxOf(image.width, image.height) > MAX_IMAGE_SIDE } == true } ->
                FULL_SIZE_IMAGE_VERSION
            drawing.layers.any { it.locked || it.blend != LayerBlend.Normal || it.placement.flipped } -> 4
            imagePlacements.any { it.crop?.let { crop -> crop.inverted || crop.featherPx > 0 } == true } -> 3
            drawing.width > MAX_IMAGE_SIDE || drawing.height > MAX_IMAGE_SIDE ||
                imagePlacements.any { it != ImagePlacement() } -> 2
            else -> 1
        }
        output.writeInt(MAGIC)
        output.writeInt(version)
        output.writeUTF(drawing.title)
        output.writeLong(drawing.modified)
        output.writeInt(drawing.width)
        output.writeInt(drawing.height)
        output.writeInt(drawing.paper)
        output.writeInt(drawing.layers.size)
        drawing.layers.forEach { layer ->
            output.writeUTF(layer.id)
            output.writeUTF(layer.name)
            output.writeBoolean(layer.visible)
            output.writeFloat(layer.opacity)
            if (version >= TEXT_VERSION) {
                output.writeBoolean(layer.text != null)
                layer.text?.let { text ->
                    output.writeUTF(text.content)
                    output.writeUTF(text.font.name)
                    output.writeInt(text.size)
                    output.writeInt(text.color)
                    output.writeBoolean(text.bold)
                    output.writeBoolean(text.italic)
                    output.writeBoolean(text.underline)
                    output.writeBoolean(text.strike)
                    output.writeUTF(text.align.name)
                    output.writeInt(text.wrapWidth)
                }
            }
            val image = layer.image?.let {
                ByteArrayOutputStream().apply { check(it.compress(Bitmap.CompressFormat.PNG, 100, this)) }.toByteArray()
            }
            output.writeInt(image?.size ?: 0)
            image?.let(output::write)
            if (version >= 2) {
                val edited = (image != null || layer.text != null) && layer.placement != ImagePlacement()
                output.writeBoolean(edited)
                if (edited) writePlacement(output, layer.placement, version)
            }
            if (version >= 4) {
                output.writeBoolean(layer.locked)
                output.writeByte(layer.blend.ordinal)
            }
            output.writeInt(layer.strokes.size)
            layer.strokes.forEach { stroke ->
                output.writeByte(stroke.brush.tool.ordinal)
                output.writeInt(stroke.brush.color)
                output.writeFloat(stroke.brush.width)
                output.writeInt(stroke.points.size)
                stroke.points.forEach { point ->
                    output.writeFloat(point.x)
                    output.writeFloat(point.y)
                    output.writeFloat(point.pressure)
                }
            }
        }
    }

    private fun readPlacement(input: DataInputStream, version: Int): ImagePlacement {
        val x = input.readFloat().also { require(it in -4f..5f) }
        val y = input.readFloat().also { require(it in -4f..5f) }
        val scale = input.readFloat().also { require(it in 0.05f..20f) }
        val rotation = input.readFloat().also { require(it in -360f..360f) }
        val flipped = version >= 4 && input.readBoolean()
        val crop = if (input.readBoolean()) {
            val shape = CropShape.entries[input.readUnsignedByte().bounded(0, CropShape.entries.lastIndex)]
            val range = if (shape == CropShape.Freeform) 3..MAX_CROP_POINTS else 2..2
            val points = List(input.readInt().bounded(range.first, range.last)) {
                Point(input.readFloat().also { require(it in 0f..1f) },
                    input.readFloat().also { require(it in 0f..1f) })
            }
            val inverted = version >= 3 && input.readBoolean()
            val feather = if (version >= 3) input.readUnsignedByte().bounded(0, MAX_FEATHER_PX) else 0
            Crop(shape, points, inverted, feather)
        } else null
        return ImagePlacement(x, y, scale, rotation, crop, flipped)
    }

    private fun writePlacement(output: DataOutputStream, placement: ImagePlacement, version: Int) {
        output.writeFloat(placement.centerX)
        output.writeFloat(placement.centerY)
        output.writeFloat(placement.scale)
        output.writeFloat(placement.rotation)
        if (version >= 4) output.writeBoolean(placement.flipped)
        val crop = placement.crop
        output.writeBoolean(crop != null)
        if (crop != null) {
            output.writeByte(crop.shape.ordinal)
            output.writeInt(crop.points.size)
            crop.points.forEach { point ->
                output.writeFloat(point.x)
                output.writeFloat(point.y)
            }
            if (version >= 3) {
                output.writeBoolean(crop.inverted)
                output.writeByte(crop.featherPx)
            }
        }
    }

    fun delete(id: String) {
        project(id).delete()
        check(!project(id).baseFile.exists()) { "The drawing could not be deleted." }
    }

    fun thumbnail(id: String): Bitmap {
        val renderer = DrawingRenderer()
        return renderer.bitmap(load(id), 256)
    }

    fun preview(id: String): Bitmap = DrawingRenderer().bitmap(load(id), 1600)

    fun exportPng(drawing: Drawing, folder: Uri?) {
        val name = drawing.title.map { if (it.isISOControl() || it in "/\\:\"<>|?*") '_' else it }
            .joinToString("").trim('.', ' ').ifBlank { "LibreSketch" }
        when {
            folder != null -> writeDocument(drawing, name, folder)
            Build.VERSION.SDK_INT >= 29 -> publishPicture(drawing, name)
            else -> writeLegacyPicture(drawing, name)
        }
    }

    fun folderName(folder: Uri): String {
        val documentId = DocumentsContract.getTreeDocumentId(folder)
        val label = runCatching {
            val document = DocumentsContract.buildDocumentUriUsingTree(folder, documentId)
            val fields = arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            context.contentResolver.query(document, fields, null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull()
        return label?.takeIf { it.isNotBlank() }
            ?: documentId.substringAfter(':').trimEnd('/').substringAfterLast('/').ifBlank { "Selected folder" }
    }

    private fun writeDocument(drawing: Drawing, name: String, folder: Uri) {
        val resolver = context.contentResolver
        val directory = DocumentsContract.buildDocumentUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
        val entry = DocumentsContract.createDocument(resolver, directory, "image/png", "$name.png")
            ?: throw IOException("Cannot create a PNG in the selected folder")
        try {
            writePng(drawing) { resolver.openOutputStream(entry) ?: throw IOException("Cannot open PNG") }
        } catch (failure: Throwable) {
            try {
                DocumentsContract.deleteDocument(resolver, entry)
            } catch (cleanup: Exception) {
                failure.addSuppressed(cleanup)
            }
            throw failure
        }
    }

    @RequiresApi(29)
    private fun publishPicture(drawing: Drawing, name: String) {
        val resolver = context.contentResolver
        val fields = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "$name.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val pictures = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val entry = resolver.insert(pictures, fields) ?: throw IOException("Cannot create a PNG in Pictures")
        try {
            writePng(drawing) { resolver.openOutputStream(entry) ?: throw IOException("Cannot open PNG") }
            val published = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
            check(resolver.update(entry, published, null, null) == 1)
        } catch (failure: Throwable) {
            try {
                resolver.delete(entry, null, null)
            } catch (cleanup: Exception) {
                failure.addSuppressed(cleanup)
            }
            throw failure
        }
    }

    @Suppress("DEPRECATION")
    private fun writeLegacyPicture(drawing: Drawing, name: String) {
        val pictures = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
        pictures.mkdirs()
        check(pictures.isDirectory)
        var suffix = 0
        val file = generateSequence {
            val label = if (suffix == 0) name else "$name ($suffix)"
            suffix++
            File(pictures, "$label.png")
        }.first { it.createNewFile() }
        try {
            writePng(drawing, file::outputStream)
        } catch (failure: Throwable) {
            file.delete()
            throw failure
        }
        MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), arrayOf("image/png"), null)
    }

    private fun writePng(drawing: Drawing, open: () -> OutputStream) {
        val bitmap = DrawingRenderer().bitmap(drawing, maxOf(drawing.width, drawing.height))
        try {
            open().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            bitmap.recycle()
        }
    }

    fun importImage(uri: Uri): Bitmap {
        val source = android.graphics.ImageDecoder.createSource(context.contentResolver, uri)
        return android.graphics.ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val size = info.size
            val scale = minOf(1f, MAX_IMAGE_SIDE.toFloat() / maxOf(size.width, size.height))
            decoder.setTargetSize(maxOf(1, (size.width * scale).toInt()), maxOf(1, (size.height * scale).toInt()))
            decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
        }
    }

    private data class ProjectHeader(val summary: ProjectSummary, val version: Int)

    private fun header(id: String, input: DataInputStream): ProjectHeader {
        require(input.readInt() == MAGIC)
        val version = input.readInt().bounded(1, FORMAT_VERSION)
        val title = input.readUTF()
        val modified = input.readLong()
        val width = input.readInt()
        val height = input.readInt()
        require(validCanvasSize(width, height))
        return ProjectHeader(ProjectSummary(id, title, modified, width, height), version)
    }

    private fun decodeImage(bytes: ByteArray, version: Int): Bitmap {
        val info = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, info)
        if (version >= FULL_SIZE_IMAGE_VERSION) require(validCanvasSize(info.outWidth, info.outHeight))
        else require(info.outWidth in 1..MAX_IMAGE_SIDE && info.outHeight in 1..MAX_IMAGE_SIDE)
        return requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
    }

    private fun <T> read(id: String, block: (DataInputStream) -> T): T = project(id).openRead().use { raw ->
        DataInputStream(BufferedInputStream(GZIPInputStream(raw))).use(block)
    }

    private fun project(id: String): AtomicFile {
        require(UUID.fromString(id).toString() == id)
        return AtomicFile(File(projects, id + EXTENSION))
    }

    private fun Int.bounded(min: Int, max: Int): Int = also { require(it in min..max) }
    private fun Float.finite(): Float = also { require(it.isFinite()) }

    companion object {
        private const val MAGIC = 0x4c534b31
        private const val FULL_SIZE_IMAGE_VERSION = 5
        private const val TEXT_VERSION = 6
        private const val FORMAT_VERSION = TEXT_VERSION
        private const val EXTENSION = ".lsk"
        private const val MAX_IMAGE_SIDE = 1800
        private const val MAX_IMAGE_BYTES = 16 * 1024 * 1024
        private const val MAX_FULL_SIZE_IMAGE_BYTES = 40 * 1024 * 1024
        const val MAX_PROJECT_POINTS = 1_000_000
        const val MAX_LAYER_STROKES = 5000
        const val MAX_CROP_POINTS = 1024
        val executor = Executors.newSingleThreadExecutor()
    }
}
