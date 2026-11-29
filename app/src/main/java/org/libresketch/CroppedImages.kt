// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.util.LruCache
import androidx.core.graphics.createBitmap
import kotlin.math.roundToInt

/** Composites from the original image in image space, before applying the layer transform. */
internal class CroppedImages {
    private val color = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val coveragePaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }
    private val outline = Path()
    private val transform = Matrix()
    private data class MaskKey(val width: Int, val height: Int, val crop: Crop)
    private val masks = object : LruCache<MaskKey, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: MaskKey, bitmap: Bitmap): Int = bitmap.allocationByteCount
        override fun create(key: MaskKey): Bitmap = buildCoverage(key.width, key.height, key.crop)
    }

    fun draw(canvas: Canvas, image: Bitmap, destination: RectF, crop: Crop?) {
        if (destination.isEmpty) return
        when {
            crop == null -> canvas.drawBitmap(image, null, destination, color)
            crop.featherPx == 0 -> {
                val checkpoint = canvas.save()
                crop.outline(outline)
                transform.setScale(destination.width(), destination.height())
                transform.postTranslate(destination.left, destination.top)
                outline.transform(transform)
                if (crop.inverted) canvas.clipOutPath(outline) else canvas.clipPath(outline)
                canvas.drawBitmap(image, null, destination, color)
                canvas.restoreToCount(checkpoint)
            }
            else -> {
                val coverage = requireNotNull(masks.get(MaskKey(image.width, image.height, crop)))
                val checkpoint = canvas.saveLayer(destination, null)
                canvas.drawBitmap(image, null, destination, color)
                canvas.drawBitmap(coverage, null, destination, coveragePaint)
                canvas.restoreToCount(checkpoint)
            }
        }
    }

    private fun buildCoverage(sourceWidth: Int, sourceHeight: Int, crop: Crop): Bitmap {
        val scale = minOf(1f, MAX_MASK_SIDE.toFloat() / maxOf(sourceWidth, sourceHeight))
        val width = (sourceWidth * scale).roundToInt().coerceAtLeast(1)
        val height = (sourceHeight * scale).roundToInt().coerceAtLeast(1)
        val mask = createBitmap(width, height)
        val contour = Canvas(mask)
        contour.scale(width.toFloat(), height.toFloat())
        contour.drawPath(crop.outline(), Paint())

        val pixels = IntArray(width * height)
        mask.getPixels(pixels, 0, width, 0, 0, width, height)
        val kept = BooleanArray(pixels.size) { (pixels[it] ushr 24 >= 128) != crop.inverted }
        val distance = edgeDistances(kept, width, height)
        val radius = (crop.featherPx * scale).coerceAtLeast(0.5f)
        for (index in pixels.indices) {
            val magnitude = distance[index] / ORTHOGONAL.toFloat() + 0.5f
            val signed = if (kept[index]) magnitude else -magnitude
            val t = (0.5f + signed / (2f * radius)).coerceIn(0f, 1f)
            // Smoothstep gives the edge a gradual falloff without blurring the source image.
            pixels[index] = (255f * t * t * (3f - 2f * t)).roundToInt() shl 24
        }
        mask.setPixels(pixels, 0, width, 0, 0, width, height)
        return mask
    }

    private fun edgeDistances(kept: BooleanArray, width: Int, height: Int): IntArray {
        // Seed only actual selection transitions. An all-in or all-out image has no edge to feather.
        val distance = IntArray(kept.size) { Int.MAX_VALUE / 4 }
        for (y in 0 until height) {
            for (x in 0 until width) {
                val i = y * width + x
                val inside = kept[i]
                if ((x > 0 && kept[i - 1] != inside) || (x + 1 < width && kept[i + 1] != inside) ||
                    (y > 0 && kept[i - width] != inside) || (y + 1 < height && kept[i + width] != inside)) {
                    distance[i] = 0
                }
            }
        }
        // Propagate the nearest edge in both scan directions with 3–4 chamfer costs.
        for (y in 0 until height) {
            for (x in 0 until width) {
                val i = y * width + x
                var value = distance[i]
                if (x > 0) value = minOf(value, distance[i - 1] + ORTHOGONAL)
                if (y > 0) {
                    value = minOf(value, distance[i - width] + ORTHOGONAL)
                    if (x > 0) value = minOf(value, distance[i - width - 1] + DIAGONAL)
                    if (x + 1 < width) value = minOf(value, distance[i - width + 1] + DIAGONAL)
                }
                distance[i] = value
            }
        }
        for (y in height - 1 downTo 0) {
            for (x in width - 1 downTo 0) {
                val i = y * width + x
                var value = distance[i]
                if (x + 1 < width) value = minOf(value, distance[i + 1] + ORTHOGONAL)
                if (y + 1 < height) {
                    value = minOf(value, distance[i + width] + ORTHOGONAL)
                    if (x > 0) value = minOf(value, distance[i + width - 1] + DIAGONAL)
                    if (x + 1 < width) value = minOf(value, distance[i + width + 1] + DIAGONAL)
                }
                distance[i] = value
            }
        }
        return distance
    }

    private companion object {
        const val MAX_MASK_SIDE = 768
        const val ORTHOGONAL = 3
        const val DIAGONAL = 4
    }
}
