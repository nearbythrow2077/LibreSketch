// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.RenderNode
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import androidx.core.graphics.withMatrix
import java.util.UUID
import kotlin.math.min

internal const val DEFAULT_SIZE = 1200
internal const val MAX_LAYERS = 12
internal const val MAX_CANVAS_SIDE = 4096
internal const val MAX_CANVAS_PIXELS = 8_388_608

internal fun validCanvasSize(width: Int, height: Int): Boolean =
    width in 1..MAX_CANVAS_SIDE && height in 1..MAX_CANVAS_SIDE && width * height <= MAX_CANVAS_PIXELS

internal fun newId(): String = UUID.randomUUID().toString()

internal enum class Tool { Pen, Marker, Eraser }
internal enum class LayerBlend(val mode: PorterDuff.Mode?) {
    Normal(null), Multiply(null), Screen(PorterDuff.Mode.SCREEN), Add(PorterDuff.Mode.ADD);
    val supported: Boolean get() = this != Multiply || Build.VERSION.SDK_INT >= 29
}

internal data class Brush(val tool: Tool = Tool.Pen, val color: Int = Color.rgb(45, 54, 60), val width: Float = 12f) {
    val effectiveAlpha: Int
        get() = if (tool == Tool.Marker) Color.alpha(color) * 83 / 255 else Color.alpha(color)
}
internal data class Point(val x: Float, val y: Float, val pressure: Float = 1f)
internal data class Stroke(val brush: Brush, val points: List<Point>)

internal data class Layer @JvmOverloads constructor(
    val id: String = newId(),
    val name: String = "Layer 1",
    val visible: Boolean = true,
    val opacity: Float = 1f,
    val image: Bitmap? = null,
    val strokes: List<Stroke> = emptyList(),
    val placement: ImagePlacement = ImagePlacement(),
    val locked: Boolean = false,
    val blend: LayerBlend = LayerBlend.Normal,
    val text: TextLabel? = null,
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

internal fun Drawing.insertAbove(activeId: String, layer: Layer): Drawing {
    val index = layers.indexOfFirst { it.id == activeId }
    return copy(layers = layers.toMutableList().apply { add(if (index < 0) size else index + 1, layer) })
}

internal class DrawingRenderer(interactive: Boolean = false) {
    private val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val images = CroppedImages()
    private val imageBounds = RectF()
    private val imageMatrix = Matrix()
    private val clear = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    private val partialErase = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
    private val erasePaint = Paint()
    private val strokeBounds = RectF()
    private val composite = Paint()
    private val legacyBlend = LayerBlend.entries.associateWith { it.mode?.let(::PorterDuffXfermode) }
    private val hardware = if (interactive && Build.VERSION.SDK_INT >= 29) HardwareLayers() else null

    fun draw(canvas: Canvas, drawing: Drawing, activeLayer: String? = null, preview: Stroke? = null,
        transform: Matrix? = null) {
        render(canvas, drawing, activeLayer, preview, transform, freshBitmap = false)
    }

    private fun render(canvas: Canvas, drawing: Drawing, activeLayer: String?, preview: Stroke?,
        transform: Matrix?, freshBitmap: Boolean) {
        val clip = canvas.save()
        canvas.clipRect(0f, 0f, drawing.width.toFloat(), drawing.height.toFloat())
        // A newly allocated transparent bitmap can itself isolate the first layer's eraser.
        // Composite the paper behind it before drawing the rest of the stack.
        val backgroundLayer = if (!freshBitmap) null else drawing.layers.firstOrNull()?.takeIf {
            it.visible && it.opacity == 1f && it.blend == LayerBlend.Normal && hasEraser(it)
        }
        if (backgroundLayer == null) canvas.drawColor(drawing.paper)
        if (Build.VERSION.SDK_INT >= 29) hardware?.retain(drawing.layers)
        for (layer in drawing.layers) {
            if (!layer.visible || layer.opacity <= 0f) continue
            val pending = preview.takeIf { layer.id == activeLayer }
            val isolated = layer.blend != LayerBlend.Normal || layer.opacity < 1f ||
                pending?.brush?.tool == Tool.Eraser ||
                layer !== backgroundLayer && (hardware == null || !canvas.isHardwareAccelerated) && hasEraser(layer)
            val checkpoint = if (isolated) {
                composite.alpha = (layer.opacity * 255).toInt()
                if (Build.VERSION.SDK_INT >= 29) {
                    composite.blendMode = when (layer.blend) {
                        LayerBlend.Normal -> null
                        LayerBlend.Multiply -> BlendMode.MULTIPLY
                        LayerBlend.Screen -> BlendMode.SCREEN
                        LayerBlend.Add -> BlendMode.PLUS
                    }
                } else composite.xfermode = legacyBlend.getValue(layer.blend)
                canvas.saveLayer(0f, 0f, drawing.width.toFloat(), drawing.height.toFloat(), composite)
            } else {
                canvas.save()
            }
            if (transform != null && layer.id == activeLayer) canvas.concat(transform)
            if (hardware != null && canvas.isHardwareAccelerated && Build.VERSION.SDK_INT >= 29) {
                hardware.draw(canvas, drawing, layer, ::drawContent)
            } else {
                drawContent(canvas, drawing, layer)
            }
            pending?.let { stroke(canvas, it) }
            canvas.restoreToCount(checkpoint)
            if (layer === backgroundLayer) canvas.drawColor(drawing.paper, PorterDuff.Mode.DST_OVER)
        }
        canvas.restoreToCount(clip)
    }

    private fun drawContent(canvas: Canvas, drawing: Drawing, layer: Layer) {
        layer.image?.let { bitmap ->
            canvas.withMatrix(layer.placement.matrix(bitmap, drawing.width, drawing.height, imageMatrix)) {
                imageBounds.set(0f, 0f, 1f, 1f)
                images.draw(this, bitmap, imageBounds, layer.placement.crop)
            }
        }
        layer.text?.draw(canvas, drawing, layer.placement)
        layer.strokes.forEach { stroke(canvas, it) }
    }

    fun bitmap(drawing: Drawing, longestSide: Int): Bitmap {
        val scale = min(1f, longestSide.toFloat() / maxOf(drawing.width, drawing.height))
        val bitmap = createBitmap(maxOf(1, (drawing.width * scale).toInt()),
            maxOf(1, (drawing.height * scale).toInt()))
        val canvas = Canvas(bitmap)
        canvas.scale(bitmap.width.toFloat() / drawing.width, bitmap.height.toFloat() / drawing.height)
        render(canvas, drawing, null, null, null, freshBitmap = true)
        return bitmap
    }

    fun sample(drawing: Drawing, x: Int, y: Int): Int {
        val pixel = createBitmap(1, 1)
        try {
            val canvas = Canvas(pixel)
            canvas.translate(-x.toFloat(), -y.toFloat())
            draw(canvas, drawing)
            return pixel[0, 0]
        } finally {
            pixel.recycle()
        }
    }

    private fun stroke(canvas: Canvas, stroke: Stroke) {
        val points = stroke.points
        val first = points.firstOrNull() ?: return
        val brush = stroke.brush
        val effectiveAlpha = brush.effectiveAlpha
        if (effectiveAlpha == 0) return
        mark.color = brush.color
        val width = brush.width
        var group: Int? = null
        if (effectiveAlpha < 255) {
            strokeBounds.set(first.x, first.y, first.x, first.y)
            for (point in points) {
                strokeBounds.left = minOf(strokeBounds.left, point.x)
                strokeBounds.top = minOf(strokeBounds.top, point.y)
                strokeBounds.right = maxOf(strokeBounds.right, point.x)
                strokeBounds.bottom = maxOf(strokeBounds.bottom, point.y)
            }
            val pad = width / 2f + 2f
            strokeBounds.inset(-pad, -pad)
            mark.alpha = 255
            group = if (brush.tool == Tool.Eraser) {
                erasePaint.alpha = effectiveAlpha
                erasePaint.xfermode = partialErase
                canvas.saveLayer(strokeBounds, erasePaint)
            } else canvas.saveLayerAlpha(strokeBounds, effectiveAlpha)
        }
        mark.xfermode = if (brush.tool == Tool.Eraser && group == null) clear else null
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
        if (group != null) canvas.restoreToCount(group)
        mark.xfermode = null
    }
}

private fun hasEraser(layer: Layer): Boolean = layer.strokes.any { it.brush.tool == Tool.Eraser }

/** Retain committed drawing commands in the hardware display list across input frames. */
@RequiresApi(29)
private class HardwareLayers {
    private data class Cached(val layer: Layer, val width: Int, val height: Int, val node: RenderNode)
    private val layers = mutableMapOf<String, Cached>()

    fun retain(visibleLayers: List<Layer>) {
        if (layers.size > visibleLayers.size || layers.keys.any { id -> visibleLayers.none { it.id == id } }) {
            layers.keys.retainAll(visibleLayers.map { it.id }.toSet())
        }
    }

    fun draw(canvas: Canvas, drawing: Drawing, layer: Layer, record: (Canvas, Drawing, Layer) -> Unit) {
        val cached = layers[layer.id]
        val node = cached?.node ?: RenderNode("LibreSketch layer")
        if (cached == null || cached.layer.strokes !== layer.strokes || cached.layer.image !== layer.image ||
            cached.layer.text != layer.text || cached.layer.placement != layer.placement || cached.width != drawing.width || cached.height != drawing.height ||
            !node.hasDisplayList()) {
            node.setClipToBounds(false)
            node.setPosition(0, 0, drawing.width, drawing.height)
            val recording = node.beginRecording()
            try {
                if (hasEraser(layer)) {
                    val checkpoint = recording.saveLayer(null, null)
                    record(recording, drawing, layer)
                    recording.restoreToCount(checkpoint)
                } else record(recording, drawing, layer)
            } finally {
                node.endRecording()
            }
            layers[layer.id] = Cached(layer, drawing.width, drawing.height, node)
        }
        canvas.drawRenderNode(node)
    }
}
