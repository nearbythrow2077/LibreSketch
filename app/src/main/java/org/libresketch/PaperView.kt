// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Region
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.core.graphics.withMatrix
import androidx.core.graphics.withTranslation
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
    private var strokeStartAxis = 0f
    private var hiddenRails = 0
    private val selectionEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.BLACK }
    private val selectionDash = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.WHITE }
    private var dashScale = 0f
    private var selectionTool: SelectionTool? = null
    private var selectedRegion: Region? = null
    private var selectionOutline: Path? = null
    private var selectionGesture: SelectionGesture? = null
    private var selectionEnabled = true
    private var selectionStartedOnPaper = false

    var brush = Brush()
    var historyTaps = false
    var rotateCanvas = true
    var verticalRails = false
    var reserveRailSpace = true
    var samplingColor = false
        set(value) {
            if (field == value) return
            clearStroke()
            field = value
            contentDescription = if (value) "Canvas color sampler" else "Drawing canvas"
            invalidate()
        }
    var onStrokeLimit: () -> Unit = {}
    private var limitReported = false
    var onStroke: (Stroke) -> Unit = {}
    var onUndo: () -> Unit = {}
    var onRedo: () -> Unit = {}
    var onColorSampled: (Int) -> Unit = {}
    var onViewportChanged: (Boolean) -> Unit = {}
    var onRailsHidden: (Int) -> Unit = {}
    var onSelectArea: (Region, Boolean) -> Unit = { _, _ -> }
    var onMagicSelect: (Point) -> Unit = {}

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

    fun bindSelection(tool: SelectionTool?, region: Region?, enabled: Boolean) {
        if (tool != selectionTool || !enabled) selectionGesture = null
        selectionTool = tool
        selectionEnabled = enabled
        if (selectedRegion !== region) {
            selectedRegion = region
            selectionOutline = region?.boundaryPath
        }
        if (tool != null) contentDescription = "Selection canvas"
        else if (!samplingColor) contentDescription = "Drawing canvas"
    }

    fun resetViewport() {
        zoom = 1f
        rotation = 0f
        offsetX = 0f
        offsetY = 0f
        onViewportChanged(false)
        invalidate()
    }

    fun viewportCenter(): Point {
        val doc = drawing ?: return Point(0.5f, 0.5f)
        if (updateViewport(doc) <= 0f) return Point(0.5f, 0.5f)
        mapPoint(width / 2f, height / 2f)
        return Point((coordinates[0] / doc.width).coerceIn(0f, 1f),
            (coordinates[1] / doc.height).coerceIn(0f, 1f))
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
            if (selectionTool != null) drawSelection(this, scale)
        }
    }

    private fun drawSelection(canvas: Canvas, scale: Float) {
        if (dashScale != scale) {
            dashScale = scale
            val unit = displayDensity / scale
            selectionEdge.strokeWidth = 2.5f * unit
            selectionDash.strokeWidth = 1.5f * unit
            selectionDash.pathEffect = DashPathEffect(floatArrayOf(5f * unit, 4f * unit), 0f)
        }
        val gesture = selectionGesture
        selectionOutline?.let { path ->
            canvas.withTranslation(gesture?.offsetX?.toFloat() ?: 0f, gesture?.offsetY?.toFloat() ?: 0f) {
                drawPath(path, selectionEdge)
                drawPath(path, selectionDash)
            }
        }
        gesture?.outline?.let { path ->
            canvas.drawPath(path, selectionEdge)
            canvas.drawPath(path, selectionDash)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val doc = drawing ?: return false
        if (updateViewport(doc) <= 0f) return false

        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            touch.start(event)
            clearStroke()
            strokeStartAxis = if (verticalRails) event.x else event.y
            parent.requestDisallowInterceptTouchEvent(true)
            mapPoint(event.x, event.y)
            val tool = selectionTool
            val onPaper = paperBounds.contains(coordinates[0], coordinates[1])
            selectionStartedOnPaper = tool != null && onPaper && selectionEnabled
            if (selectionStartedOnPaper && tool != null && tool != SelectionTool.Magic) {
                selectionGesture = SelectionGesture(tool, Point(coordinates[0], coordinates[1]),
                    doc.width, doc.height, selectedRegion)
            }
            if (tool == null && !samplingColor && onPaper &&
                doc.layers.any { it.id == activeLayer && it.visible && !it.locked }) {
                limitReported = false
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
                selectionGesture = null
            }
            MotionEvent.ACTION_POINTER_UP -> touch.pointerUp(event)
            MotionEvent.ACTION_MOVE -> {
                touch.move(event) { from, to -> transformViewport(doc, from, to) }
                if (touch.maxPointers == 1 && preview != null) {
                    appendMotion(event)
                    updateRailVisibility(if (verticalRails) event.x else event.y)
                }
                selectionGesture?.let { gesture ->
                    if (selectionTool == SelectionTool.Lasso) {
                        for (index in 0 until event.historySize) {
                            gesture.update(documentPoint(event.getHistoricalX(index), event.getHistoricalY(index)))
                        }
                    }
                    gesture.update(documentPoint(event.x, event.y))
                }
            }
            MotionEvent.ACTION_UP -> {
                val gesture = touch.tapCount(event)
                when {
                    touch.maxPointers > 1 -> when (gesture.takeIf { historyTaps }) {
                        2 -> onUndo()
                        3 -> onRedo()
                        else -> Unit
                    }
                    selectionTool != null && selectionEnabled && selectionStartedOnPaper -> {
                        val point = documentPoint(event.x, event.y)
                        if (selectionTool == SelectionTool.Magic && gesture == 1 && paperBounds.contains(point.x, point.y)) {
                            onMagicSelect(point)
                        } else selectionGesture?.let { selection ->
                            selection.update(point)
                            selection.finish()?.let { onSelectArea(it, selectionTool == SelectionTool.MoveOutline) }
                        }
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
                selectionGesture = null
                parent.requestDisallowInterceptTouchEvent(false)
            }
            MotionEvent.ACTION_CANCEL -> {
                clearStroke()
                selectionGesture = null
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
        if (points.lastOrNull() == point) return
        if (points.size < ProjectStore.MAX_STROKE_POINTS) points.add(point)
        else if (!limitReported) {
            limitReported = true
            onStrokeLimit()
        }
    }

    private fun mapPoint(x: Float, y: Float) {
        coordinates[0] = x
        coordinates[1] = y
        viewToDocument.mapPoints(coordinates)
    }

    private fun documentPoint(x: Float, y: Float): Point {
        mapPoint(x, y)
        return Point(coordinates[0], coordinates[1])
    }

    private fun clearStroke() {
        preview = null
        points.clear()
        if (hiddenRails != 0) {
            hiddenRails = 0
            onRailsHidden(0)
        }
    }

    private fun updateRailVisibility(position: Float) {
        if (!reserveRailSpace) return
        val extent = if (verticalRails) width else height
        val railEdge = railInsetDp * displayDensity
        val distance = 28f * displayDensity
        val retreat = 86f * displayDensity
        val movement = 14f * displayDensity
        documentToView.mapRect(viewportBounds, paperBounds)
        val start = if (verticalRails) viewportBounds.left else viewportBounds.top
        val end = if (verticalRails) viewportBounds.right else viewportBounds.bottom
        val nearStart = if (hiddenRails and 1 != 0) position < railEdge + retreat
        else start < railEdge && position < railEdge + distance && strokeStartAxis - position > movement
        val nearEnd = if (hiddenRails and 2 != 0) position > extent - railEdge - retreat
        else end > extent - railEdge && position > extent - railEdge - distance && position - strokeStartAxis > movement
        val hidden = (if (nearStart) 1 else 0) or (if (nearEnd) 2 else 0)
        if (hidden != hiddenRails) {
            hiddenRails = hidden
            onRailsHidden(hidden)
        }
    }

    private fun transformViewport(doc: Drawing, from: Pinch, to: Pinch) {
        val nextZoom = (zoom * to.length / from.length).coerceIn(0.25f, 6f)
        val ratio = nextZoom / zoom
        val turn = if (rotateCanvas) to.angle - from.angle else 0f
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
        onViewportChanged(zoom != 1f || rotation != 0f || offsetX != 0f || offsetY != 0f)
    }

    private fun updateViewport(doc: Drawing): Float {
        val inset = if (reserveRailSpace) railInsetDp * displayDensity * 2f else 0f
        val availableWidth = if (verticalRails) (width - inset).coerceAtLeast(width / 2f) else width.toFloat()
        val availableHeight = if (verticalRails) height.toFloat() else (height - inset).coerceAtLeast(height / 2f)
        val scale = min(availableWidth / doc.width, availableHeight / doc.height) * zoom
        if (scale <= 0f) return 0f
        paperBounds.set(0f, 0f, doc.width.toFloat(), doc.height.toFloat())
        documentToView.setTranslate(-paperBounds.centerX(), -paperBounds.centerY())
        documentToView.postScale(scale, scale)
        documentToView.postRotate(rotation)
        documentToView.postTranslate(width / 2f + offsetX, height / 2f + offsetY)
        return if (documentToView.invert(viewToDocument)) scale else 0f
    }

    private companion object {
        const val railInsetDp = 62f
    }
}
