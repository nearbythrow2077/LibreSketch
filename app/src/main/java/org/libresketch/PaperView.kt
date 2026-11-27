// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import androidx.core.graphics.withTranslation
import kotlin.math.min

internal class PaperView(context: Context) : View(context) {
    private val drawingRenderer = DrawingRenderer(interactive = true)
    private val frame = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val paperBounds = RectF()
    private val points = mutableListOf<Point>()
    private var drawing: Drawing? = null
    private var activeLayer = ""
    private var preview: Stroke? = null
    private var zoom = 1f
    private var offsetX = 0f
    private var offsetY = 0f
    private var lastFocus: Pair<Float, Float>? = null
    private var transforming = false
    private val gesture = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val next = (zoom * detector.scaleFactor).coerceIn(1f, 6f)
            val ratio = next / zoom
            val centerX = detector.focusX - width / 2f
            val centerY = detector.focusY - height / 2f
            offsetX = centerX - (centerX - offsetX) * ratio
            offsetY = centerY - (centerY - offsetY) * ratio
            zoom = next
            constrainPan()
            invalidate()
            return true
        }
    }).apply {
        isQuickScaleEnabled = false
        isStylusScaleEnabled = false
    }

    var brush = Brush()
    var onStroke: (Stroke) -> Unit = {}

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        contentDescription = "Drawing canvas"
    }

    fun bind(document: Drawing, layer: String, border: Int) {
        if (drawing?.id != document.id) {
            resetZoom()
        }
        if (activeLayer != layer) {
            clearStroke()
        }
        drawing = document
        activeLayer = layer
        frame.color = border
        frame.strokeWidth = resources.displayMetrics.density
        invalidate()
    }

    private fun resetZoom() {
        zoom = 1f
        offsetX = 0f
        offsetY = 0f
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val doc = drawing ?: return
        val scale = sheetScale(doc)
        if (scale <= 0f) return
        updateBounds(doc, scale)
        canvas.withTranslation(paperBounds.left, paperBounds.top) {
            scale(scale, scale)
            drawingRenderer.draw(this, doc, activeLayer, preview)
        }
        canvas.drawRect(paperBounds, frame)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val doc = drawing ?: return false
        val scale = sheetScale(doc)
        if (scale <= 0f) return false
        if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
            transforming = true
            clearStroke()
            lastFocus = null
        }
        gesture.onTouchEvent(event)
        if (transforming) {
            if (event.actionMasked == MotionEvent.ACTION_MOVE && event.pointerCount > 1) {
                val focus = (0 until event.pointerCount).map { event.getX(it) }.average().toFloat() to
                    (0 until event.pointerCount).map { event.getY(it) }.average().toFloat()
                lastFocus?.let { (x, y) ->
                    offsetX += focus.first - x
                    offsetY += focus.second - y
                    constrainPan()
                }
                lastFocus = focus
            } else if (event.actionMasked == MotionEvent.ACTION_POINTER_UP) {
                lastFocus = null
            } else if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                transforming = false
                lastFocus = null
                parent.requestDisallowInterceptTouchEvent(false)
            }
            invalidate()
            return true
        }

        updateBounds(doc, scale)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent.requestDisallowInterceptTouchEvent(true)
                if (paperBounds.contains(event.x, event.y) && doc.layers.any { it.id == activeLayer && it.visible }) {
                    preview = Stroke(brush, points)
                    addPoint(event.x, event.y, event.pressure, event.getToolType(0), scale)
                }
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                val stroke = preview
                if (stroke != null) {
                    val toolType = event.getToolType(0)
                    for (history in 0 until event.historySize) {
                        addPoint(event.getHistoricalX(history), event.getHistoricalY(history),
                            event.getHistoricalPressure(history), toolType, scale)
                    }
                    addPoint(event.x, event.y, event.pressure, toolType, scale)
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        onStroke(stroke.copy(points = points.toList()))
                        clearStroke()
                        performClick()
                    }
                }
                if (event.actionMasked == MotionEvent.ACTION_UP) parent.requestDisallowInterceptTouchEvent(false)
            }
            MotionEvent.ACTION_CANCEL -> {
                clearStroke()
                parent.requestDisallowInterceptTouchEvent(false)
            }
        }
        invalidate()
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    private fun addPoint(x: Float, y: Float, pressure: Float, tool: Int, scale: Float) {
        val point = Point((x - paperBounds.left) / scale, (y - paperBounds.top) / scale,
            if (tool == MotionEvent.TOOL_TYPE_STYLUS) pressure.coerceIn(0.15f, 1f) else 1f)
        if (points.lastOrNull() != point && points.size < 100_000) points.add(point)
    }

    private fun clearStroke() {
        preview = null
        points.clear()
    }

    private fun sheetScale(doc: Drawing): Float = min(width.toFloat() / doc.width, height.toFloat() / doc.height) * zoom

    private fun updateBounds(doc: Drawing, scale: Float) {
        val x = (width - doc.width * scale) / 2f + offsetX
        val y = (height - doc.height * scale) / 2f + offsetY
        paperBounds.set(x, y, x + doc.width * scale, y + doc.height * scale)
    }

    private fun constrainPan() {
        val maxX = width * (zoom - 1f) / 2f
        val maxY = height * (zoom - 1f) / 2f
        offsetX = offsetX.coerceIn(-maxX, maxX)
        offsetY = offsetY.coerceIn(-maxY, maxY)
    }
}
