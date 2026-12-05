// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.min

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
}
