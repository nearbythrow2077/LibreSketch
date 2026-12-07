// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sign

internal fun Crop.contains(point: Point): Boolean {
    val box = bounds()
    if (!box.contains(point.x, point.y)) return false
    return when (shape) {
        CropShape.Rectangle, CropShape.Square -> true
        CropShape.Ellipse, CropShape.Circle -> {
            hypot((point.x - box.centerX()) / (box.width() / 2),
                (point.y - box.centerY()) / (box.height() / 2)) <= 1f
        }
        CropShape.Freeform -> {
            var winding = 0
            var a = points.last()
            for (b in points) {
                val side = (b.x - a.x) * (point.y - a.y) - (point.x - a.x) * (b.y - a.y)
                if (a.y <= point.y && b.y > point.y && side > 0f) winding++
                if (a.y > point.y && b.y <= point.y && side < 0f) winding--
                a = b
            }
            winding != 0
        }
    }
}

private data class CropEdges(val x: Int, val y: Int)

internal class ImageCropDrag(
    private val shape: CropShape,
    private val original: Crop?,
    private val start: Point,
    private val width: Int,
    private val height: Int,
    private val pixelsPerUnitX: Float,
    private val pixelsPerUnitY: Float,
    handleRadius: Float,
) {
    private val box = original?.takeIf { it.shape == shape }?.bounds()
    private val edges = box?.let { hitEdges(it, handleRadius) }
    private val moving = edges == null && original?.takeIf { it.shape == shape }?.contains(start) == true
    private val trace = mutableListOf(start.inImage())
    val canStart = edges != null || moving || start.x in 0f..1f && start.y in 0f..1f

    fun change(point: Point): Crop? {
        val dx = point.x - start.x
        val dy = point.y - start.y
        val points = when {
            edges != null && box != null -> resize(box, edges, dx, dy)
            moving && box != null && original != null -> {
                val x = dx.coerceIn(-box.left, 1f - box.right)
                val y = dy.coerceIn(-box.top, 1f - box.bottom)
                original.points.map { Point(it.x + x, it.y + y) }
            }
            shape == CropShape.Freeform -> {
                val next = point.inImage()
                if (trace.last() != next && trace.size < ProjectStore.MAX_CROP_POINTS) trace.add(next)
                if (trace.size < 3) return null
                trace.toList()
            }
            else -> {
                val first = start.inImage()
                val last = point.inImage()
                if (shape.hasEqualSides) {
                    val side = min(abs(last.x - first.x) * width, abs(last.y - first.y) * height)
                    listOf(first, Point(first.x + sign(last.x - first.x) * side / width,
                        first.y + sign(last.y - first.y) * side / height).inImage())
                } else listOf(first, last)
            }
        }
        return Crop(shape, points, inverted = original?.inverted == true, featherPx = original?.featherPx ?: 0)
    }

    private fun hitEdges(box: RectF, radius: Float): CropEdges? {
        if (shape == CropShape.Freeform) return null
        val x = start.x
        val y = start.y
        val left = abs(x - box.left) * pixelsPerUnitX
        val right = abs(x - box.right) * pixelsPerUnitX
        val top = abs(y - box.top) * pixelsPerUnitY
        val bottom = abs(y - box.bottom) * pixelsPerUnitY
        val horizontal = if (left <= right) -1 else 1
        val vertical = if (top <= bottom) -1 else 1
        if (shape == CropShape.Rectangle || shape == CropShape.Square) {
            val horizontalEdge = horizontal.takeIf { min(left, right) <= radius &&
                y in (box.top - radius / pixelsPerUnitY)..(box.bottom + radius / pixelsPerUnitY) } ?: 0
            val verticalEdge = vertical.takeIf { min(top, bottom) <= radius &&
                x in (box.left - radius / pixelsPerUnitX)..(box.right + radius / pixelsPerUnitX) } ?: 0
            return CropEdges(horizontalEdge, verticalEdge).takeUnless { it.x == 0 && it.y == 0 }
        }
        val sideDistance = hypot(min(left, right), (y - box.centerY()) * pixelsPerUnitY)
        val endDistance = hypot(min(top, bottom), (x - box.centerX()) * pixelsPerUnitX)
        if (min(sideDistance, endDistance) <= radius) {
            return if (sideDistance <= endDistance) CropEdges(horizontal, 0) else CropEdges(0, vertical)
        }
        val radialX = (x - box.centerX()) / (box.width() / 2)
        val radialY = (y - box.centerY()) / (box.height() / 2)
        val radialDistance = hypot(radialX, radialY)
        if (radialDistance == 0f) return null
        val distance = hypot((x - box.centerX()) * pixelsPerUnitX, (y - box.centerY()) * pixelsPerUnitY)
        return CropEdges(horizontal, vertical).takeIf { abs(1f - 1f / radialDistance) * distance <= radius }
    }

    private fun resize(box: RectF, edges: CropEdges, dx: Float, dy: Float): List<Point> {
        val widthPixels = (box.width() + edges.x * dx) * width
        val heightPixels = (box.height() + edges.y * dy) * height
        if (!shape.hasEqualSides) {
            return listOf(
                Point(if (edges.x == -1) (box.left + dx).coerceIn(0f, (box.right - 1f / width).coerceAtLeast(0f)) else box.left,
                    if (edges.y == -1) (box.top + dy).coerceIn(0f, (box.bottom - 1f / height).coerceAtLeast(0f)) else box.top),
                Point(if (edges.x == 1) (box.right + dx).coerceIn((box.left + 1f / width).coerceAtMost(1f), 1f) else box.right,
                    if (edges.y == 1) (box.bottom + dy).coerceIn((box.top + 1f / height).coerceAtMost(1f), 1f) else box.bottom),
            )
        }
        val anchorX = anchor(box.left, box.right, edges.x)
        val anchorY = anchor(box.top, box.bottom, edges.y)
        val extentX = maxExtent(anchorX, edges.x) * width
        val extentY = maxExtent(anchorY, edges.y) * height
        val requested = when {
            edges.x == 0 -> heightPixels
            edges.y == 0 -> widthPixels
            else -> (widthPixels + heightPixels) / 2f
        }
        val side = requested.coerceIn(1f.coerceAtMost(min(extentX, extentY)), min(extentX, extentY))
        val horizontal = interval(anchorX, side / width, edges.x)
        val vertical = interval(anchorY, side / height, edges.y)
        return listOf(Point(horizontal.first, vertical.first).inImage(), Point(horizontal.second, vertical.second).inImage())
    }

    private fun anchor(start: Float, end: Float, edge: Int) =
        when (edge) { -1 -> end; 1 -> start; else -> (start + end) / 2f }

    private fun maxExtent(anchor: Float, edge: Int) =
        when (edge) { -1 -> anchor; 1 -> 1f - anchor; else -> 2f * min(anchor, 1f - anchor) }

    private fun interval(anchor: Float, length: Float, edge: Int) = when (edge) {
        -1 -> (anchor - length) to anchor
        1 -> anchor to (anchor + length)
        else -> (anchor - length / 2) to (anchor + length / 2)
    }
}

private val CropShape.hasEqualSides: Boolean get() = this == CropShape.Square || this == CropShape.Circle

private fun Point.inImage() = Point(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))
