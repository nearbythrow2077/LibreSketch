// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import androidx.core.graphics.withTranslation
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sign

internal class ImageEditView(context: Context) : View(context) {
    private val renderer = DrawingRenderer(interactive = true)
    private val croppedPreview = CroppedImages()
    private val fadedImage = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = 70 }
    private val guide = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val pin = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val density = resources.displayMetrics.density
    private val bounds = RectF()
    private val outline = Path()
    private val cropMatrix = Matrix()
    private val freeform = mutableListOf<Point>()
    private var document: Drawing? = null
    private var layer: Layer? = null
    private var placement = ImagePlacement()
    private var mode = ImageEditMode.Crop
    private var shape = CropShape.Rectangle
    private var previous: Point? = null
    private var pinch: Pair<Point, Point>? = null
    private var corner = false
    private var startCrop: Point? = null
    private var fixedCropCorner: Point? = null
    private var movingCrop = false
    private var gestureStart: ImagePlacement? = null
    private var candidate: Crop? = null
    var onChange: (ImagePlacement) -> Unit = {}

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        guide.strokeWidth = 2f * density
    }

    fun bind(drawing: Drawing, selected: Layer, value: ImagePlacement, editMode: ImageEditMode, cropShape: CropShape, accent: Int) {
        document = drawing
        layer = selected
        placement = value
        if (mode != editMode || shape != cropShape) clearGesture()
        mode = editMode
        shape = cropShape
        guide.color = accent
        contentDescription = if (mode == ImageEditMode.Crop) "Image crop canvas" else "Image transform canvas"
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val drawing = document ?: return
        val selected = layer ?: return
        val bitmap = selected.image ?: return
        if (mode == ImageEditMode.Crop) {
            fit(bitmap.width, bitmap.height)
            val crop = candidate ?: placement.crop
            if (crop != null) canvas.drawBitmap(bitmap, null, bounds, fadedImage)
            croppedPreview.draw(canvas, bitmap, bounds, crop)
            val path = crop?.outline(outline) ?: return
            cropMatrix.setScale(bounds.width(), bounds.height())
            cropMatrix.postTranslate(bounds.left, bounds.top)
            path.transform(cropMatrix)
            canvas.drawPath(path, guide)
            if (crop.shape != CropShape.Freeform) {
                val box = crop.bounds()
                for (x in listOf(box.left, box.right)) for (y in listOf(box.top, box.bottom)) {
                    val cx = bounds.left + x * bounds.width()
                    val cy = bounds.top + y * bounds.height()
                    canvas.drawCircle(cx, cy, 5f * density, pin)
                    canvas.drawCircle(cx, cy, 5f * density, guide)
                }
            }
        } else {
            val scale = fit(drawing.width, drawing.height)
            val preview = drawing.copy(layers = drawing.layers.map {
                if (it.id == selected.id) it.copy(placement = placement, visible = true,
                    opacity = if (it.opacity == 0f) 1f else it.opacity) else it
            })
            canvas.withTranslation(bounds.left, bounds.top) {
                scale(scale, scale)
                renderer.draw(this, preview)
            }
            val corners = transformCorners(drawing, selected, scale)
            outline.apply {
                rewind()
                moveTo(corners[0], corners[1])
                for (i in 2..6 step 2) lineTo(corners[i], corners[i + 1])
                close()
            }
            canvas.drawPath(outline, guide)
            for (i in 0..6 step 2) {
                canvas.drawCircle(corners[i], corners[i + 1], 6f * density, pin)
                canvas.drawCircle(corners[i], corners[i + 1], 6f * density, guide)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val drawing = document ?: return false
        val selected = layer ?: return false
        val image = selected.image ?: return false
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            parent.requestDisallowInterceptTouchEvent(true)
            gestureStart = placement
        }
        if (mode == ImageEditMode.Crop) {
            fit(image.width, image.height)
            cropTouch(event, image.width, image.height)
        } else {
            val scale = fit(drawing.width, drawing.height)
            transformTouch(event, drawing, selected, scale)
        }
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            if (event.actionMasked == MotionEvent.ACTION_CANCEL) gestureStart?.let(::update)
            else {
                if (mode == ImageEditMode.Transform && placement.rotation != gestureStart?.rotation) {
                    val angle = (placement.rotation / 90f).roundToInt() * 90f
                    if (abs(placement.rotation - angle) <= 3f) update(placement.copy(rotation = angle % 360f))
                }
                performClick()
            }
            clearGesture()
            parent.requestDisallowInterceptTouchEvent(false)
        }
        invalidate()
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    private fun cropTouch(event: MotionEvent, imageWidth: Int, imageHeight: Int) {
        val current = normalPoint(event.x, event.y)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val oldCrop = placement.crop?.takeIf { it.shape == shape && shape != CropShape.Freeform }
                oldCrop?.bounds()?.let { box ->
                    for ((x, oppositeX) in listOf(box.left to box.right, box.right to box.left)) {
                        for ((y, oppositeY) in listOf(box.top to box.bottom, box.bottom to box.top)) {
                            if (hypot(event.x - bounds.left - x * bounds.width(),
                                    event.y - bounds.top - y * bounds.height()) <= 18f * density) {
                                fixedCropCorner = Point(oppositeX, oppositeY)
                            }
                        }
                    }
                    movingCrop = fixedCropCorner == null && box.contains(current.x, current.y)
                }
                if (fixedCropCorner == null && !bounds.contains(event.x, event.y)) return
                startCrop = current
                freeform.add(current)
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                val first = startCrop ?: return
                val oldCrop = placement.crop
                val points = if (shape == CropShape.Freeform) {
                    if (freeform.size < ProjectStore.MAX_CROP_POINTS && freeform.last() != current) freeform.add(current)
                    if (freeform.size >= 3) freeform.toList() else null
                } else if (movingCrop && oldCrop != null) {
                    val box = oldCrop.bounds()
                    val dx = (current.x - first.x).coerceIn(-box.left, 1f - box.right)
                    val dy = (current.y - first.y).coerceIn(-box.top, 1f - box.bottom)
                    oldCrop.points.map { Point(it.x + dx, it.y + dy) }
                } else {
                    val anchor = fixedCropCorner ?: first
                    val last = if (shape == CropShape.Circle || shape == CropShape.Square) {
                        val width = (current.x - anchor.x) * imageWidth
                        val height = (current.y - anchor.y) * imageHeight
                        val side = min(abs(width), abs(height))
                        Point((anchor.x + sign(width) * side / imageWidth).coerceIn(0f, 1f),
                            (anchor.y + sign(height) * side / imageHeight).coerceIn(0f, 1f))
                    } else current
                    listOf(anchor, last)
                }
                candidate = points?.let { Crop(shape, it, inverted = oldCrop?.inverted == true) }
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    candidate?.let {
                        val area = it.bounds()
                        if (area.width() * imageWidth >= 1f && area.height() * imageHeight >= 1f) {
                            update(placement.copy(crop = it.copy(featherPx = oldCrop?.featherPx ?: 0)))
                        }
                    }
                }
            }
        }
    }

    private fun transformTouch(event: MotionEvent, drawing: Drawing, selected: Layer, scale: Float) {
        if (scale <= 0f) return
        fun point(index: Int) = Point((event.getX(index) - bounds.left) / scale, (event.getY(index) - bounds.top) / scale)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val corners = transformCorners(drawing, selected, scale)
                corner = (0..6 step 2).any { hypot(event.x - corners[it], event.y - corners[it + 1]) <= 24f * density }
                previous = point(0)
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> {
                pinch = null
                previous = null
                corner = false
            }
            MotionEvent.ACTION_MOVE -> {
                val current = point(0)
                if (event.pointerCount >= 2) {
                    val second = point(1)
                    pinch?.let { (oldFirst, oldSecond) ->
                        val angle = angle(current, second) - angle(oldFirst, oldSecond)
                        val oldDistance = distance(oldFirst, oldSecond)
                        if (oldDistance > 0.5f) {
                            changeTransform(drawing, mid(oldFirst, oldSecond), mid(current, second),
                                distance(current, second) / oldDistance, angle)
                        }
                    }
                    pinch = current to second
                } else {
                    previous?.let { old ->
                        if (corner) {
                            val center = Point(placement.centerX * drawing.width, placement.centerY * drawing.height)
                            val oldDistance = distance(center, old)
                            if (oldDistance > 0.5f) changeTransform(drawing, center, center,
                                distance(center, current) / oldDistance, angle(center, current) - angle(center, old))
                        } else changeTransform(drawing, old, current, 1f, 0f)
                    }
                    previous = current
                }
            }
        }
    }

    private fun changeTransform(drawing: Drawing, from: Point, to: Point, factor: Float, radians: Float) {
        val scale = (placement.scale * factor).coerceIn(0.05f, 20f)
        val ratio = scale / placement.scale
        val x = (placement.centerX * drawing.width - from.x) * ratio
        val y = (placement.centerY * drawing.height - from.y) * ratio
        val centerX = (to.x + x * cos(radians) - y * sin(radians)) / drawing.width
        val centerY = (to.y + x * sin(radians) + y * cos(radians)) / drawing.height
        val degrees = Math.toDegrees(radians.toDouble()).toFloat()
        update(placement.copy(centerX = centerX.coerceIn(-4f, 5f), centerY = centerY.coerceIn(-4f, 5f),
            scale = scale, rotation = (placement.rotation + degrees) % 360f))
    }

    private fun update(value: ImagePlacement) {
        placement = value
        onChange(value)
    }

    private fun clearGesture() {
        previous = null
        pinch = null
        startCrop = null
        fixedCropCorner = null
        movingCrop = false
        candidate = null
        gestureStart = null
        freeform.clear()
    }

    private fun normalPoint(x: Float, y: Float) =
        Point(((x - bounds.left) / bounds.width()).coerceIn(0f, 1f), ((y - bounds.top) / bounds.height()).coerceIn(0f, 1f))

    private fun transformCorners(drawing: Drawing, selected: Layer, scale: Float): FloatArray {
        val crop = placement.crop?.takeUnless { it.inverted }?.bounds() ?: RectF(0f, 0f, 1f, 1f)
        val corners = floatArrayOf(crop.left, crop.top, crop.right, crop.top,
            crop.right, crop.bottom, crop.left, crop.bottom)
        placement.matrix(requireNotNull(selected.image), drawing.width, drawing.height).apply {
            postScale(scale, scale)
            postTranslate(bounds.left, bounds.top)
            mapPoints(corners)
        }
        return corners
    }

    private fun fit(contentWidth: Int, contentHeight: Int): Float {
        val pad = 16f * density
        val scale = min(((width - 2 * pad) / contentWidth).coerceAtLeast(0f),
            ((height - 2 * pad) / contentHeight).coerceAtLeast(0f))
        val x = (width - contentWidth * scale) / 2f
        val y = (height - contentHeight * scale) / 2f
        bounds.set(x, y, width - x, height - y)
        return scale
    }

    private fun distance(a: Point, b: Point) = hypot(b.x - a.x, b.y - a.y)
    private fun angle(a: Point, b: Point) = atan2(b.y - a.y, b.x - a.x)
    private fun mid(a: Point, b: Point) = Point((a.x + b.x) / 2f, (a.y + b.y) / 2f)
}
