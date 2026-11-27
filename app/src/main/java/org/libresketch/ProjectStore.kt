// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.AtomicFile
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException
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
        .mapNotNull { id -> runCatching { read(id) { header(id, it) } }.getOrNull() }
        .sortedByDescending { it.modified }.toList()

    fun load(id: String): Drawing = read(id) { input ->
        val summary = header(id, input)
        val paper = input.readInt()
        var remainingPoints = MAX_PROJECT_POINTS
        val layers = List(input.readInt().bounded(1, MAX_LAYERS)) {
            val layerId = input.readUTF().also { UUID.fromString(it) }
            val name = input.readUTF()
            val visible = input.readBoolean()
            val opacity = input.readFloat().also { require(it in 0f..1f) }
            val bytes = input.readInt().bounded(0, MAX_IMAGE_BYTES)
            val bitmap = if (bytes == 0) null else decodeImage(ByteArray(bytes).also(input::readFully))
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
            Layer(layerId, name, visible, opacity, bitmap, strokes)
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
        output.writeInt(MAGIC)
        output.writeInt(FORMAT_VERSION)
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
            val image = layer.image?.let {
                ByteArrayOutputStream().apply { check(it.compress(Bitmap.CompressFormat.PNG, 100, this)) }.toByteArray()
            }
            output.writeInt(image?.size ?: 0)
            image?.let(output::write)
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

    fun delete(id: String) {
        project(id).delete()
        check(!project(id).baseFile.exists()) { "The drawing could not be deleted." }
    }

    fun thumbnail(id: String): Bitmap {
        val renderer = DrawingRenderer()
        return renderer.bitmap(load(id), 256)
    }

    fun export(drawing: Drawing, uri: Uri) {
        val bitmap = DrawingRenderer().bitmap(drawing, maxOf(drawing.width, drawing.height))
        try {
            val stream = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Cannot open export")
            stream.use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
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

    private fun header(id: String, input: DataInputStream): ProjectSummary {
        require(input.readInt() == MAGIC && input.readInt() == FORMAT_VERSION)
        return ProjectSummary(id, input.readUTF(), input.readLong(),
            input.readInt().bounded(1, MAX_IMAGE_SIDE), input.readInt().bounded(1, MAX_IMAGE_SIDE))
    }

    private fun decodeImage(bytes: ByteArray): Bitmap {
        val info = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, info)
        require(info.outWidth in 1..MAX_IMAGE_SIDE && info.outHeight in 1..MAX_IMAGE_SIDE)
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
        private const val FORMAT_VERSION = 1
        private const val EXTENSION = ".lsk"
        private const val MAX_IMAGE_SIDE = 1800
        private const val MAX_IMAGE_BYTES = 16 * 1024 * 1024
        const val MAX_PROJECT_POINTS = 1_000_000
        const val MAX_LAYER_STROKES = 5000
        val executor = Executors.newSingleThreadExecutor()
    }
}
