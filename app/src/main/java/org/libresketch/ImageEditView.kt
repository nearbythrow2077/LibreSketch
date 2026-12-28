// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.core.graphics.get
import androidx.core.graphics.withMatrix
import androidx.core.graphics.withSave
import androidx.core.graphics.withTranslation
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

internal class ImageEditView(context: Context) : View(context) {
    private val renderer = DrawingRenderer(interactive = true)
    private val croppedPreview = CroppedImages()
    private val imagePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val fadedImage = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = 75 }
    private val guide = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val pin = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val density = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val bounds = RectF()
    private val unitBounds = RectF(0f, 0f, 1f, 1f)
    private val outline = Path()
    private val cropToView = Matrix()
    private val viewToCrop = Matrix()
    private val coordinates = FloatArray(2)

    private var document: Drawing? = null
    private var frame: LayerTransform? = null
    private var layer: Layer? = null
    private var placement = ImagePlacement()
    private var mode = ImageEditMode.Crop
    private var shape = CropShape.Rectangle
    private var cropDrag: ImageCropDrag? = null
    private var candidate: Crop? = null
    private var gestureStart: ImagePlacement? = null
    private var down = Point(0f, 0f)
    private var moved = false
    private var movable = false
    private var corner = false
    private var previous: Point? = null
    private var pinch: Pair<Point, Point>? = null
    private var rotation = 0f

    var onChange: (ImagePlacement) -> Unit = {}
    var onLayerPicked: (String) -> Unit = {}

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        guide.strokeWidth = 2f * density
    }

    fun bind(drawing: Drawing, selected: Layer, value: ImagePlacement, editMode: ImageEditMode, cropShape: CropShape, accent: Int,
        transform: LayerTransform? = null) {
        frame = transform
        if (layer?.id != selected.id || mode != editMode || shape != cropShape) clearGesture()
        document = drawing
        layer = selected
        placement = value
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
        val bitmap = selected.image
        if (mode == ImageEditMode.Crop) {
            if (bitmap == null) return
            if (fitCrop(bitmap) > 0f) drawCrop(canvas, bitmap)
        } else {
            val scale = fitDrawing(drawing)
            if (scale <= 0f) return
            val preview = drawing.copy(layers = drawing.layers.map {
                if (it.id == selected.id) it.copy(placement = if (frame == null) placement else it.placement, visible = true,
                    opacity = if (it.opacity == 0f) 1f else it.opacity) else it
            })
            canvas.withTranslation(bounds.left, bounds.top) {
                scale(scale, scale)
                renderer.draw(this, preview, selected.id, transform = frame?.matrix(placement))
            }
            val corners = transformCorners(drawing, bitmap, scale)
            outline.apply {
                rewind()
                moveTo(corners[0], corners[1])
                for (i in 2..6 step 2) lineTo(corners[i], corners[i + 1])
                close()
            }
            canvas.drawPath(outline, guide)
            for (i in 0..6 step 2) drawPin(canvas, corners[i], corners[i + 1], 6f)
        }
    }

    private fun drawCrop(canvas: Canvas, bitmap: Bitmap) {
        val crop = candidate ?: placement.crop
        canvas.withMatrix(cropToView) {
            if (crop != null) drawBitmap(bitmap, null, unitBounds, fadedImage)
            if (candidate == null) {
                croppedPreview.draw(this, bitmap, unitBounds, crop)
            } else if (crop != null) {
                // Use the outline during movement. Rebuild the feathered mask when the drag ends.
                withSave {
                    if (crop.inverted) clipOutPath(crop.outline(outline)) else clipPath(crop.outline(outline))
                    drawBitmap(bitmap, null, unitBounds, imagePaint)
                }
            }
        }
        crop ?: return
        val path = crop.outline(outline)
        path.transform(cropToView)
        canvas.drawPath(path, guide)
        val box = crop.bounds()
        val handles = when (crop.shape) {
            CropShape.Rectangle, CropShape.Square -> floatArrayOf(box.left, box.top, box.right, box.top,
                box.right, box.bottom, box.left, box.bottom, box.centerX(), box.top,
                box.right, box.centerY(), box.centerX(), box.bottom, box.left, box.centerY())
            CropShape.Ellipse, CropShape.Circle -> floatArrayOf(box.centerX(), box.top, box.right, box.centerY(),
                box.centerX(), box.bottom, box.left, box.centerY())
            CropShape.Freeform -> return
        }
        cropToView.mapPoints(handles)
        for (i in handles.indices step 2) drawPin(canvas, handles[i], handles[i + 1], 5f)
    }

    private fun drawPin(canvas: Canvas, x: Float, y: Float, radius: Float) {
        canvas.drawCircle(x, y, radius * density, pin)
        canvas.drawCircle(x, y, radius * density, guide)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val drawing = document ?: return false
        val selected = layer ?: return false
        val image = selected.image
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            clearGesture()
            parent.requestDisallowInterceptTouchEvent(true)
            gestureStart = placement
            down = Point(event.x, event.y)
            rotation = placement.rotation
        }
        if (action == MotionEvent.ACTION_MOVE && distance(down, Point(event.x, event.y)) >= slop) moved = true
        if (action == MotionEvent.ACTION_POINTER_DOWN) moved = true
        if (mode == ImageEditMode.Crop) {
            if (image == null) return false
            val scale = fitCrop(image)
            if (scale > 0f) cropTouch(event, image, scale)
        } else {
            val scale = fitDrawing(drawing)
            if (scale > 0f) transformTouch(event, drawing, selected, image, scale)
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (action == MotionEvent.ACTION_CANCEL) {
                gestureStart?.takeIf { it != placement }?.let(::update)
            } else if (!moved) performClick()
            clearGesture()
            parent.requestDisallowInterceptTouchEvent(false)
        }
        invalidate()
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    private fun cropTouch(event: MotionEvent, image: Bitmap, scale: Float) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cropDrag = ImageCropDrag(shape, placement.crop, cropPoint(event.x, event.y), image.width, image.height,
                    image.width * scale, image.height * scale, 16f * density).takeIf { it.canStart }
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                cropDrag = null
                candidate = null
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                val drag = cropDrag ?: return
                if (!moved) return
                if (shape == CropShape.Freeform && event.actionMasked == MotionEvent.ACTION_MOVE) {
                    for (index in 0 until event.historySize) {
                        drag.change(cropPoint(event.getHistoricalX(index), event.getHistoricalY(index)))
                    }
                }
                candidate = drag.change(cropPoint(event.x, event.y))
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    candidate?.let {
                        val area = it.bounds()
                        if (area.width() * image.width >= 0.999f && area.height() * image.height >= 0.999f) {
                            update(placement.copy(crop = it))
                        }
                    }
                }
            }
        }
    }

    private fun transformTouch(event: MotionEvent, drawing: Drawing, selected: Layer, image: Bitmap?, scale: Float) {
        fun point(index: Int) = Point((event.getX(index) - bounds.left) / scale, (event.getY(index) - bounds.top) / scale)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val corners = transformCorners(drawing, image, scale)
                corner = (0..6 step 2).any { hypot(event.x - corners[it], event.y - corners[it + 1]) <= 22f * density }
                val touch = point(0)
                val local = image?.let { imagePoint(it, drawing, placement, touch) }
                movable = frame != null || corner || local != null &&
                    (placement.crop?.takeUnless { it.inverted }?.bounds() ?: unitBounds).contains(local.x, local.y)
                previous = touch
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (movable && event.pointerCount == 2) pinch = point(0) to point(1)
                previous = null
                corner = false
            }
            MotionEvent.ACTION_POINTER_UP -> {
                pinch = null
                previous = (0 until event.pointerCount).firstOrNull { it != event.actionIndex }?.let(::point)
            }
            MotionEvent.ACTION_MOVE -> {
                if (!movable || !moved) return
                val current = point(0)
                if (event.pointerCount >= 2) {
                    val second = point(1)
                    pinch?.let { (oldFirst, oldSecond) ->
                        val oldDistance = distance(oldFirst, oldSecond)
                        if (oldDistance > 0.5f) {
                            changeTransform(drawing, mid(oldFirst, oldSecond), mid(current, second),
                                distance(current, second) / oldDistance, angle(current, second) - angle(oldFirst, oldSecond))
                        }
                    }
                    pinch = current to second
                } else {
                    dragImage(drawing, image, current)
                }
            }
            MotionEvent.ACTION_UP -> {
                if (moved && movable) dragImage(drawing, image, point(0))
                else if (frame == null && !moved && !corner) imageAt(drawing, point(0))?.takeUnless { it == selected.id }?.let(onLayerPicked)
            }
        }
    }

    private fun dragImage(drawing: Drawing, image: Bitmap?, current: Point) {
        previous?.takeUnless { it == current }?.let { old ->
            if (corner) {
                val center = frame?.center(placement) ?: placement.visibleCenter(requireNotNull(image), drawing.width, drawing.height)
                val oldDistance = distance(center, old)
                if (oldDistance > 0.5f) changeTransform(drawing, center, center,
                    distance(center, current) / oldDistance, angle(center, current) - angle(center, old))
            } else changeTransform(drawing, old, current, 1f, 0f)
        }
        previous = current
    }

    private fun imageAt(drawing: Drawing, touch: Point): String? {
        if (touch.x !in 0f..<drawing.width.toFloat() || touch.y !in 0f..<drawing.height.toFloat()) return null
        return drawing.layers.asReversed().firstOrNull { entry ->
            val bitmap = entry.image ?: return@firstOrNull false
            if (!entry.visible || entry.locked || entry.opacity <= 0f) return@firstOrNull false
            val value = if (entry.id == layer?.id) placement else entry.placement
            val point = imagePoint(bitmap, drawing, value, touch) ?: return@firstOrNull false
            val inside = unitBounds.contains(point.x, point.y)
            val crop = value.crop
            val kept = crop == null || crop.contains(point) != crop.inverted
            inside && kept && Color.alpha(bitmap[
                (point.x * bitmap.width).toInt().coerceIn(0, bitmap.width - 1),
                (point.y * bitmap.height).toInt().coerceIn(0, bitmap.height - 1)]) > 0
        }?.id
    }

    private fun imagePoint(image: Bitmap, drawing: Drawing, value: ImagePlacement, touch: Point): Point? {
        val inverse = Matrix()
        if (!value.matrix(image, drawing.width, drawing.height).invert(inverse)) return null
        return map(inverse, touch.x, touch.y)
    }

    private fun changeTransform(drawing: Drawing, from: Point, to: Point, factor: Float, radians: Float) {
        val nextScale = (placement.scale * factor).coerceIn(frame?.scales ?: 0.05f..20f)
        rotation += Math.toDegrees(radians.toDouble()).toFloat()
        val rightAngle = (rotation / 90f).roundToInt() * 90f
        val angle = when {
            radians == 0f -> placement.rotation
            abs(rotation - rightAngle) <= 2f -> rightAngle
            else -> rotation
        }
        update(placement.transformed(drawing.width, drawing.height, from, to, nextScale, angle))
    }

    private fun update(value: ImagePlacement) {
        if (value == placement) return
        placement = value
        onChange(value)
    }

    private fun clearGesture() {
        previous = null
        pinch = null
        cropDrag = null
        candidate = null
        gestureStart = null
        moved = false
        movable = false
        corner = false
    }

    private fun map(matrix: Matrix, x: Float, y: Float): Point {
        coordinates[0] = x
        coordinates[1] = y
        matrix.mapPoints(coordinates)
        return Point(coordinates[0], coordinates[1])
    }

    private fun cropPoint(x: Float, y: Float) = map(viewToCrop, x, y)

    private fun transformCorners(drawing: Drawing, image: Bitmap?, scale: Float): FloatArray {
        val crop = frame?.bounds ?: placement.crop?.takeUnless { it.inverted }?.bounds() ?: unitBounds
        val corners = floatArrayOf(crop.left, crop.top, crop.right, crop.top,
            crop.right, crop.bottom, crop.left, crop.bottom)
        val matrix = frame?.matrix(placement) ?: placement.matrix(requireNotNull(image), drawing.width, drawing.height)
        matrix.apply {
            postScale(scale, scale)
            postTranslate(bounds.left, bounds.top)
            mapPoints(corners)
        }
        return corners
    }

    private fun fitCrop(bitmap: Bitmap): Float {
        val radians = Math.toRadians(placement.rotation.toDouble())
        val cosine = abs(cos(radians)).toFloat()
        val sine = abs(sin(radians)).toFloat()
        val scale = fit(bitmap.width * cosine + bitmap.height * sine, bitmap.width * sine + bitmap.height * cosine)
        cropToView.setTranslate(-0.5f, -0.5f)
        cropToView.postScale(bitmap.width * scale * if (placement.flipped) -1f else 1f, bitmap.height * scale)
        cropToView.postRotate(placement.rotation)
        cropToView.postTranslate(width / 2f, height / 2f)
        return if (cropToView.invert(viewToCrop)) scale else 0f
    }

    private fun fitDrawing(drawing: Drawing): Float {
        val scale = fit(drawing.width.toFloat(), drawing.height.toFloat())
        val x = (width - drawing.width * scale) / 2f
        val y = (height - drawing.height * scale) / 2f
        bounds.set(x, y, width - x, height - y)
        return scale
    }

    private fun fit(contentWidth: Float, contentHeight: Float): Float {
        val pad = 16f * density
        return min(((width - 2 * pad) / contentWidth).coerceAtLeast(0f),
            ((height - 2 * pad) / contentHeight).coerceAtLeast(0f))
    }

    private fun distance(a: Point, b: Point) = hypot(b.x - a.x, b.y - a.y)
    private fun angle(a: Point, b: Point) = atan2(b.y - a.y, b.x - a.x)
    private fun mid(a: Point, b: Point) = Point((a.x + b.x) / 2f, (a.y + b.y) / 2f)
}
