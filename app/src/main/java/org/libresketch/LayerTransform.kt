// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import android.graphics.Matrix
import android.graphics.RectF

internal val STROKE_WIDTHS = 0.05f..4000f

/** A temporary frame in drawing coordinates. The original layer stays untouched until Apply. */
internal class LayerTransform(val drawing: Drawing, val layer: Layer) {
    val bounds = RectF().apply {
        layer.text?.let { set(it.bounds(drawing, layer.placement)) }
        layer.image?.let { image ->
            val crop = layer.placement.crop?.takeUnless { it.inverted }
            set(crop?.bounds() ?: RectF(0f, 0f, 1f, 1f))
            layer.placement.matrix(image, drawing.width, drawing.height).mapRect(this)
        }
        for (stroke in layer.strokes) {
            if (stroke.brush.tool == Tool.Eraser) continue
            for (point in stroke.points) {
                val radius = stroke.brush.width * point.pressure / 2f
                union(point.x - radius, point.y - radius, point.x + radius, point.y + radius)
            }
        }
    }

    // Constrain the whole transform before preview, never clamp individual brush widths on Apply.
    val scales = layer.strokes.fold(0.05f..20f) { range, stroke ->
        maxOf(range.start, STROKE_WIDTHS.start / stroke.brush.width)..
            minOf(range.endInclusive, STROKE_WIDTHS.endInclusive / stroke.brush.width)
    }

    val initial = ImagePlacement(bounds.centerX() / drawing.width, bounds.centerY() / drawing.height)

    fun center(value: ImagePlacement) = Point(value.centerX * drawing.width, value.centerY * drawing.height)

    fun matrix(value: ImagePlacement) = Matrix().apply {
        setTranslate(-bounds.centerX(), -bounds.centerY())
        postScale(if (value.flipped) -value.scale else value.scale, value.scale)
        postRotate(value.rotation)
        postTranslate(value.centerX * drawing.width, value.centerY * drawing.height)
    }

    fun apply(value: ImagePlacement): Layer? {
        if (value.scale !in scales) return null
        if (value == initial) return layer
        val matrix = matrix(value)
        val xy = FloatArray(2)
        fun map(point: Point): Point {
            xy[0] = point.x
            xy[1] = point.y
            matrix.mapPoints(xy)
            return Point(xy[0], xy[1], point.pressure)
        }
        val image = layer.placement
        val placement = if (layer.image == null && layer.text == null) image else {
            val pivot = map(center(image))
            // Reflecting rotated content reverses its original rotation.
            image.copy(
                centerX = pivot.x / drawing.width,
                centerY = pivot.y / drawing.height,
                rotation = (value.rotation + if (value.flipped) -image.rotation else image.rotation) % 360f,
                flipped = value.flipped xor image.flipped,
                scale = image.scale * value.scale,
            ).takeIf { it.centerX in -4f..5f && it.centerY in -4f..5f && it.scale in 0.05f..20f } ?: return null
        }
        return layer.copy(placement = placement, strokes = layer.strokes.map { stroke ->
            val width = (stroke.brush.width * value.scale).coerceIn(STROKE_WIDTHS)
            Stroke(stroke.brush.copy(width = width), stroke.points.map(::map))
        })
    }
}
