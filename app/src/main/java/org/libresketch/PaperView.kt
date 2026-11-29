// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import android.content.Context
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.core.graphics.withMatrix
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

internal class PaperView(context: Context) : View(context) {
    private val drawingRenderer = DrawingRenderer(interactive = true)
    private val frame = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val paperBounds = RectF()
    private val viewportBounds = RectF()
    private val documentToView = Matrix()
    private val viewToDocument = Matrix()
    private val coordinates = FloatArray(2)
    private val displayDensity = resources.displayMetrics.density
    private val touch = CanvasTouch(ViewConfiguration.get(context).scaledTouchSlop.toFloat())
    private val points = mutableListOf<Point>()
    private var drawing: Drawing? = null
    private var activeLayer = ""
    private var preview: Stroke? = null
    private var zoom = 1f
    private var rotation = 0f
    private var offsetX = 0f
    private var offsetY = 0f

    var brush = Brush()
    var historyTaps = true
    var samplingColor = false
        set(value) {
            if (field == value) return
            clearStroke()
            field = value
            contentDescription = if (value) "Canvas color sampler" else "Drawing canvas"
            invalidate()
        }
    var onStroke: (Stroke) -> Unit = {}
    var onUndo: () -> Unit = {}
    var onRedo: () -> Unit = {}
    var onColorSampled: (Int) -> Unit = {}

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        contentDescription = "Drawing canvas"
    }

    fun bind(document: Drawing, layer: String, border: Int) {
        if (drawing?.id != document.id) resetViewport()
        if (activeLayer != layer) clearStroke()
        drawing = document
        activeLayer = layer
        frame.color = border
        invalidate()
    }

    fun resetViewport() {
        zoom = 1f
        rotation = 0f
        offsetX = 0f
        offsetY = 0f
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val doc = drawing ?: return
        val scale = updateViewport(doc)
        if (scale <= 0f) return
        frame.strokeWidth = displayDensity / scale
        canvas.withMatrix(documentToView) {
            drawingRenderer.draw(this, doc, activeLayer, preview)
            drawRect(paperBounds, frame)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val doc = drawing ?: return false
        if (updateViewport(doc) <= 0f) return false

        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            touch.start(event)
            clearStroke()
            parent.requestDisallowInterceptTouchEvent(true)
            mapPoint(event.x, event.y)
            if (!samplingColor && paperBounds.contains(coordinates[0], coordinates[1]) &&
                doc.layers.any { it.id == activeLayer && it.visible }) {
                preview = Stroke(brush, points)
                addPoint(event.x, event.y, event.pressure, event.getToolType(0))
            }
            invalidate()
            return true
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_POINTER_DOWN -> {
                touch.pointerDown(event)
                clearStroke()
            }
            MotionEvent.ACTION_POINTER_UP -> touch.pointerUp(event)
            MotionEvent.ACTION_MOVE -> {
                touch.move(event) { from, to -> transformViewport(doc, from, to) }
                if (touch.maxPointers == 1 && preview != null) appendMotion(event)
            }
            MotionEvent.ACTION_UP -> {
                val gesture = touch.tapCount(event)
                when {
                    touch.maxPointers > 1 -> when (gesture.takeIf { historyTaps }) {
                        2 -> onUndo()
                        3 -> onRedo()
                        else -> Unit
                    }
                    samplingColor && gesture == 1 -> {
                        mapPoint(event.x, event.y)
                        if (paperBounds.contains(coordinates[0], coordinates[1])) {
                            onColorSampled(drawingRenderer.sample(doc, coordinates[0].toInt(), coordinates[1].toInt()))
                            performClick()
                        }
                    }
                    preview != null -> {
                        appendMotion(event)
                        onStroke(requireNotNull(preview).copy(points = points.toList()))
                        performClick()
                    }
                }
                clearStroke()
                parent.requestDisallowInterceptTouchEvent(false)
            }
            MotionEvent.ACTION_CANCEL -> {
                clearStroke()
                parent.requestDisallowInterceptTouchEvent(false)
            }
        }
        invalidate()
        return true
    }

    override fun performClick(): Boolean {
        return super.performClick()
    }

    private fun appendMotion(event: MotionEvent) {
        val tool = event.getToolType(0)
        for (history in 0 until event.historySize) {
            addPoint(event.getHistoricalX(history), event.getHistoricalY(history), event.getHistoricalPressure(history), tool)
        }
        addPoint(event.x, event.y, event.pressure, tool)
    }

    private fun addPoint(x: Float, y: Float, pressure: Float, tool: Int) {
        mapPoint(x, y)
        val point = Point(coordinates[0], coordinates[1],
            if (tool == MotionEvent.TOOL_TYPE_STYLUS) pressure.coerceIn(0.15f, 1f) else 1f)
        if (points.lastOrNull() != point && points.size < 100_000) points.add(point)
    }

    private fun mapPoint(x: Float, y: Float) {
        coordinates[0] = x
        coordinates[1] = y
        viewToDocument.mapPoints(coordinates)
    }

    private fun clearStroke() {
        preview = null
        points.clear()
    }

    private fun transformViewport(doc: Drawing, from: Pinch, to: Pinch) {
        val nextZoom = (zoom * to.length / from.length).coerceIn(1f, 6f)
        val ratio = nextZoom / zoom
        val turn = to.angle - from.angle
        val x = (width / 2f + offsetX - from.x) * ratio
        val y = (height / 2f + offsetY - from.y) * ratio
        offsetX = to.x + x * cos(turn) - y * sin(turn) - width / 2f
        offsetY = to.y + x * sin(turn) + y * cos(turn) - height / 2f
        zoom = nextZoom
        rotation = (rotation + Math.toDegrees(turn.toDouble()).toFloat()) % 360f
        if (updateViewport(doc) > 0f) {
            documentToView.mapRect(viewportBounds, paperBounds)
            val limitX = ((viewportBounds.width() - width) / 2f).coerceAtLeast(0f)
            val limitY = ((viewportBounds.height() - height) / 2f).coerceAtLeast(0f)
            offsetX = offsetX.coerceIn(-limitX, limitX)
            offsetY = offsetY.coerceIn(-limitY, limitY)
        }
    }

    private fun updateViewport(doc: Drawing): Float {
        val scale = min(width.toFloat() / doc.width, height.toFloat() / doc.height) * zoom
        if (scale <= 0f) return 0f
        paperBounds.set(0f, 0f, doc.width.toFloat(), doc.height.toFloat())
        documentToView.setTranslate(-paperBounds.centerX(), -paperBounds.centerY())
        documentToView.postScale(scale, scale)
        documentToView.postRotate(rotation)
        documentToView.postTranslate(width / 2f + offsetX, height / 2f + offsetY)
        return if (documentToView.invert(viewToDocument)) scale else 0f
    }
}
