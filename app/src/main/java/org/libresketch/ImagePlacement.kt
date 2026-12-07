// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.PI

internal enum class CropShape(val label: String) {
    Rectangle("Rectangle"), Square("Square"), Ellipse("Ellipse"), Circle("Circle"), Freeform("Freeform"),
}

internal data class Crop(
    val shape: CropShape,
    val points: List<Point>,
    val inverted: Boolean = false,
    val featherPx: Int = 0,
) {
    fun bounds() = RectF(points.minOf { it.x }, points.minOf { it.y }, points.maxOf { it.x }, points.maxOf { it.y })

    fun outline(path: Path = Path()): Path = path.apply {
        rewind()
        when (shape) {
            CropShape.Rectangle, CropShape.Square -> addRect(bounds(), Path.Direction.CW)
            CropShape.Ellipse, CropShape.Circle -> addOval(bounds(), Path.Direction.CW)
            CropShape.Freeform -> {
                moveTo(points.first().x, points.first().y)
                for (index in 1 until points.size) lineTo(points[index].x, points[index].y)
                close()
            }
        }
    }

    fun convertedTo(next: CropShape, imageWidth: Int, imageHeight: Int): Crop {
        val box = bounds()
        val points = when (next) {
            CropShape.Square, CropShape.Circle -> {
                val side = min(box.width() * imageWidth, box.height() * imageHeight) / 2f
                listOf(Point(box.centerX() - side / imageWidth, box.centerY() - side / imageHeight),
                    Point(box.centerX() + side / imageWidth, box.centerY() + side / imageHeight))
            }
            CropShape.Freeform -> {
                if (shape == CropShape.Ellipse || shape == CropShape.Circle) {
                    List(48) { index ->
                        val angle = 2 * PI * index / 48
                        Point(box.centerX() + cos(angle).toFloat() * box.width() / 2,
                            box.centerY() + sin(angle).toFloat() * box.height() / 2)
                    }
                } else listOf(Point(box.left, box.top), Point(box.right, box.top),
                    Point(box.right, box.bottom), Point(box.left, box.bottom))
            }
            else -> listOf(Point(box.left, box.top), Point(box.right, box.bottom))
        }
        return copy(shape = next, points = points.map { Point(it.x.coerceIn(0f, 1f), it.y.coerceIn(0f, 1f)) })
    }
}

internal const val MAX_FEATHER_PX = 64

internal data class ImagePlacement(
    val centerX: Float = 0.5f,
    val centerY: Float = 0.5f,
    val scale: Float = 1f,
    val rotation: Float = 0f,
    val crop: Crop? = null,
    val flipped: Boolean = false,
) {
    fun matrix(image: Bitmap, width: Int, height: Int, matrix: Matrix = Matrix()): Matrix {
        val fit = min(width.toFloat() / image.width, height.toFloat() / image.height) * scale
        return matrix.apply {
            setTranslate(-0.5f, -0.5f)
            postScale(image.width * fit * if (flipped) -1f else 1f, image.height * fit)
            postRotate(rotation)
            postTranslate(centerX * width, centerY * height)
        }
    }

    fun visibleCenter(image: Bitmap, width: Int, height: Int): Point {
        val mask = crop?.takeUnless { it.inverted }?.bounds()
        val center = floatArrayOf(mask?.centerX() ?: 0.5f, mask?.centerY() ?: 0.5f)
        matrix(image, width, height).mapPoints(center)
        return Point(center[0], center[1])
    }

    fun transformed(width: Int, height: Int, from: Point, to: Point, scale: Float, angle: Float): ImagePlacement {
        val ratio = scale / this.scale
        val radians = Math.toRadians((angle - rotation).toDouble())
        val cosine = cos(radians).toFloat()
        val sine = sin(radians).toFloat()
        val x = (centerX * width - from.x) * ratio
        val y = (centerY * height - from.y) * ratio
        return copy(centerX = ((to.x + x * cosine - y * sine) / width).coerceIn(-4f, 5f),
            centerY = ((to.y + x * sine + y * cosine) / height).coerceIn(-4f, 5f),
            scale = scale, rotation = angle % 360f)
    }
}
