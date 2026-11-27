// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import androidx.core.graphics.createBitmap
import java.util.UUID
import kotlin.math.min

internal const val DEFAULT_SIZE = 1200
internal const val MAX_LAYERS = 12

internal fun newId(): String = UUID.randomUUID().toString()

internal enum class Tool { Pen, Marker, Eraser }

internal data class Brush(val tool: Tool = Tool.Pen, val color: Int = Color.rgb(45, 54, 60), val width: Float = 12f)
internal data class Point(val x: Float, val y: Float, val pressure: Float = 1f)
internal data class Stroke(val brush: Brush, val points: List<Point>)

internal data class Layer(
    val id: String = newId(),
    val name: String = "Layer 1",
    val visible: Boolean = true,
    val opacity: Float = 1f,
    val image: Bitmap? = null,
    val strokes: List<Stroke> = emptyList(),
)

internal data class Drawing(
    val id: String = newId(),
    val title: String,
    val modified: Long = System.currentTimeMillis(),
    val width: Int = DEFAULT_SIZE,
    val height: Int = DEFAULT_SIZE,
    val paper: Int = Color.WHITE,
    val layers: List<Layer> = listOf(Layer()),
)

internal class DrawingRenderer {
    private val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val imageBounds = RectF()
    private val clear = PorterDuffXfermode(PorterDuff.Mode.CLEAR)

    fun draw(canvas: Canvas, drawing: Drawing, activeLayer: String? = null, preview: Stroke? = null) {
        val clip = canvas.save()
        canvas.clipRect(0f, 0f, drawing.width.toFloat(), drawing.height.toFloat())
        canvas.drawColor(drawing.paper)
        for (layer in drawing.layers) {
            if (!layer.visible || layer.opacity <= 0f) continue
            val pending = preview.takeIf { layer.id == activeLayer }
            val isolated = layer.opacity < 1f || pending?.brush?.tool == Tool.Eraser ||
                layer.strokes.any { it.brush.tool == Tool.Eraser }
            val checkpoint = if (isolated) {
                canvas.saveLayerAlpha(0f, 0f, drawing.width.toFloat(), drawing.height.toFloat(),
                    (layer.opacity * 255).toInt())
            } else {
                canvas.save()
            }
            layer.image?.let { bitmap ->
                val scale = min(drawing.width.toFloat() / bitmap.width, drawing.height.toFloat() / bitmap.height)
                val x = (drawing.width - bitmap.width * scale) / 2f
                val y = (drawing.height - bitmap.height * scale) / 2f
                imageBounds.set(x, y, x + bitmap.width * scale, y + bitmap.height * scale)
                canvas.drawBitmap(bitmap, null, imageBounds, imagePaint)
            }
            layer.strokes.forEach { stroke(canvas, it) }
            pending?.let { stroke(canvas, it) }
            canvas.restoreToCount(checkpoint)
        }
        canvas.restoreToCount(clip)
    }

    fun bitmap(drawing: Drawing, longestSide: Int): Bitmap {
        val scale = min(1f, longestSide.toFloat() / maxOf(drawing.width, drawing.height))
        val bitmap = createBitmap(maxOf(1, (drawing.width * scale).toInt()),
            maxOf(1, (drawing.height * scale).toInt()))
        val canvas = Canvas(bitmap)
        canvas.scale(bitmap.width.toFloat() / drawing.width, bitmap.height.toFloat() / drawing.height)
        draw(canvas, drawing)
        return bitmap
    }

    private fun stroke(canvas: Canvas, stroke: Stroke) {
        val points = stroke.points
        val first = points.firstOrNull() ?: return
        val brush = stroke.brush
        mark.color = brush.color
        if (brush.tool == Tool.Marker) mark.alpha = 255
        mark.xfermode = if (brush.tool == Tool.Eraser) clear else null
        val marker = if (brush.tool == Tool.Marker) canvas.saveLayerAlpha(null, 83) else null
        val width = brush.width
        if (points.size == 1) {
            canvas.drawCircle(first.x, first.y, width * first.pressure / 2f, mark)
        } else {
            for (index in 1 until points.size) {
                val a = points[index - 1]
                val b = points[index]
                mark.strokeWidth = width * (a.pressure + b.pressure) / 2f
                canvas.drawLine(a.x, a.y, b.x, b.y, mark)
            }
        }
        if (marker != null) canvas.restoreToCount(marker)
        mark.xfermode = null
    }
}
