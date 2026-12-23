// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.Rect
import android.graphics.Region
import android.graphics.RegionIterator
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withSave
import kotlin.math.ceil

internal enum class SelectionTool(val label: String) {
    Lasso("Lasso"), Rectangle("Rectangle"), Ellipse("Ellipse"), Magic("Magic"), MoveOutline("Move outline"),
}

internal enum class SelectionCombine { Replace, Add, Subtract }
internal enum class SelectionAction { Duplicate, Move, Clear }

internal val Layer.hasSelectablePixels: Boolean get() = visible && opacity > 0f && (image != null || text != null || strokes.isNotEmpty())

internal data class SelectionDraft(val original: Drawing, val drawing: Drawing, val layerId: String)

internal fun combinedSelection(previous: Region?, incoming: Region, mode: SelectionCombine): Region? {
    val result = when (mode) {
        SelectionCombine.Replace -> Region(incoming)
        SelectionCombine.Add -> Region(previous ?: incoming).apply { op(incoming, Region.Op.UNION) }
        SelectionCombine.Subtract -> previous?.let { Region(it).apply { op(incoming, Region.Op.DIFFERENCE) } }
    }
    return result?.takeUnless { it.isEmpty }
}

internal fun magicSelection(drawing: Drawing, seedX: Int, seedY: Int, tolerance: Int): Region {
    val width = drawing.width
    val height = drawing.height
    if (seedX !in 0 until width || seedY !in 0 until height) return Region()
    val pixels = IntArray(width * height)
    val bitmap = DrawingRenderer().bitmap(drawing, maxOf(width, height))
    try {
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
    } finally {
        bitmap.recycle()
    }
    val seed = seedY * width + seedX
    val color = pixels[seed]
    val alpha = Color.alpha(color)
    val red = Color.red(color)
    val green = Color.green(color)
    val blue = Color.blue(color)
    val threshold = tolerance.coerceIn(0, 255).let { it * it }
    val selected = BooleanArray(pixels.size)
    fun matches(index: Int): Boolean {
        if (selected[index]) return false
        val value = pixels[index]
        val otherAlpha = Color.alpha(value)
        if (alpha == 0 || otherAlpha == 0) return maxOf(alpha, otherAlpha) <= tolerance
        val dr = red - Color.red(value)
        val dg = green - Color.green(value)
        val db = blue - Color.blue(value)
        val da = alpha - otherAlpha
        return dr * dr + dg * dg + db * db + da * da <= 4 * threshold
    }

    val path = Path()
    var stack = IntArray(minOf(1024, pixels.size))
    var size = 0
    fun claim(index: Int) {
        val row = index / width
        val rowStart = row * width
        var left = index
        var right = index + 1
        while (left > rowStart && matches(left - 1)) left--
        while (right < rowStart + width && matches(right)) right++
        selected.fill(true, left, right)
        path.addRect((left - rowStart).toFloat(), row.toFloat(), (right - rowStart).toFloat(),
            (row + 1).toFloat(), Path.Direction.CW)
        if (size == stack.size) stack = stack.copyOf(minOf(pixels.size, stack.size * 2))
        stack[size++] = left
    }
    claim(seed)
    while (size > 0) {
        val left = stack[--size]
        val row = left / width
        val rowEnd = (row + 1) * width
        var right = left + 1
        while (right < rowEnd && selected[right]) right++
        if (row > 0) for (x in left - width until right - width) if (matches(x)) claim(x)
        if (row < height - 1) for (x in left + width until right + width) if (matches(x)) claim(x)
    }
    return Region().apply { setPath(path, Region(0, 0, width, height)) }
}

internal data class SelectedPixelEdit(val drawing: Drawing, val newLayerId: String?)

internal fun editSelectedPixels(drawing: Drawing, layer: Layer, selection: Region, action: SelectionAction): SelectedPixelEdit? {
    val renderer = DrawingRenderer()
    val isolated = layer.copy(visible = true, opacity = 1f, blend = LayerBlend.Normal)
    val bitmap = renderer.bitmap(drawing.copy(paper = Color.TRANSPARENT, layers = listOf(isolated)),
        maxOf(drawing.width, drawing.height))
    val content = selectedContentBounds(bitmap, selection)
    if (content.isEmpty) {
        bitmap.recycle()
        return null
    }
    val boundary = selection.boundaryPath
    val piece = if (action == SelectionAction.Clear) null
    else {
        // Keep tiny pieces at native scale within the image transform's supported scale range.
        val width = maxOf(content.width(), ceil(drawing.width * 0.05f).toInt())
        val height = maxOf(content.height(), ceil(drawing.height * 0.05f).toInt())
        val left = (content.centerX() - width / 2).coerceIn(0, drawing.width - width)
        val top = (content.centerY() - height / 2).coerceIn(0, drawing.height - height)
        val pixels = createBitmap(width, height)
        Canvas(pixels).withSave {
            translate(-left.toFloat(), -top.toFloat())
            clipPath(boundary)
            drawBitmap(bitmap, 0f, 0f, null)
        }
        val crop = if (content.width() == width && content.height() == height) null
        else Crop(CropShape.Rectangle, listOf(
            Point((content.left - left).toFloat() / width, (content.top - top).toFloat() / height),
            Point((content.right - left).toFloat() / width, (content.bottom - top).toFloat() / height),
        ))
        Layer(
            name = if (action == SelectionAction.Duplicate) "Selection copy" else "Moved selection",
            image = pixels, opacity = layer.opacity, blend = layer.blend,
            placement = ImagePlacement(
                centerX = (left + width / 2f) / drawing.width,
                centerY = (top + height / 2f) / drawing.height,
                scale = maxOf(width.toFloat() / drawing.width, height.toFloat() / drawing.height).coerceAtLeast(0.05f),
                crop = crop,
            ),
        )
    }
    val original = if (action == SelectionAction.Duplicate) {
        bitmap.recycle()
        layer
    } else {
        Canvas(bitmap).withSave {
            clipPath(boundary)
            drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        }
        layer.copy(image = bitmap, text = null, placement = ImagePlacement(), strokes = emptyList())
    }
    return SelectedPixelEdit(drawing.copy(layers = buildList {
        for (entry in drawing.layers) {
            if (entry.id == layer.id) {
                add(original)
                piece?.let(::add)
            } else add(entry)
        }
    }), piece?.id)
}

private fun selectedContentBounds(bitmap: Bitmap, selection: Region): Rect {
    val bounds = Rect()
    val span = Rect()
    val row = IntArray(bitmap.width)
    val iterator = RegionIterator(selection)
    while (iterator.next(span)) {
        for (y in span.top until span.bottom) {
            val width = span.width()
            bitmap.getPixels(row, 0, width, span.left, y, width, 1)
            var left = 0
            var right = width - 1
            while (left <= right && Color.alpha(row[left]) == 0) left++
            while (right >= left && Color.alpha(row[right]) == 0) right--
            if (left <= right) bounds.union(span.left + left, y, span.left + right + 1, y + 1)
        }
    }
    return bounds
}
