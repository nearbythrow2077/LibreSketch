// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import android.graphics.PointF
import android.view.MotionEvent
import kotlin.math.atan2
import kotlin.math.hypot

internal data class Pinch(val x: Float, val y: Float, val length: Float, val angle: Float) {
    constructor(event: MotionEvent) : this(
        (event.getX(0) + event.getX(1)) / 2f,
        (event.getY(0) + event.getY(1)) / 2f,
        hypot(event.getX(1) - event.getX(0), event.getY(1) - event.getY(0)),
        atan2(event.getY(1) - event.getY(0), event.getX(1) - event.getX(0)),
    )
}

/** Tracks movement before choosing between a history tap and a viewport gesture. */
internal class CanvasTouch(private val slop: Float) {
    private val origins = mutableMapOf<Int, PointF>()
    private var downAt = 0L
    private var moved = false
    private var firstTool = MotionEvent.TOOL_TYPE_UNKNOWN
    private var previousPinch: Pinch? = null

    var maxPointers = 0
        private set

    fun start(event: MotionEvent) {
        origins.clear()
        maxPointers = 1
        moved = false
        downAt = event.eventTime
        firstTool = event.getToolType(0)
        previousPinch = null
        rememberPointers(event)
    }

    fun pointerDown(event: MotionEvent) {
        maxPointers = maxOf(maxPointers, event.pointerCount)
        rememberPointers(event)
        checkMotion(event)
        previousPinch = if (event.pointerCount == 2) Pinch(event) else null
    }

    fun pointerUp(event: MotionEvent) {
        checkMotion(event)
        previousPinch = null
    }

    fun move(event: MotionEvent, transform: (Pinch, Pinch) -> Unit) {
        checkMotion(event)
        if (event.pointerCount != 2) return
        val current = Pinch(event)
        val previous = previousPinch
        if (previous == null || moved || event.eventTime - downAt > TAP_WINDOW_MS) {
            if (previous != null && previous.length >= 1f && current.length >= 1f) {
                transform(previous, current)
            }
            moved = true
            previousPinch = current
        }
    }

    fun tapCount(event: MotionEvent): Int {
        checkMotion(event)
        return if (!moved && event.eventTime - downAt <= TAP_WINDOW_MS &&
            (maxPointers == 1 || firstTool == MotionEvent.TOOL_TYPE_FINGER)) maxPointers else 0
    }

    private fun rememberPointers(event: MotionEvent) {
        for (index in 0 until event.pointerCount) {
            val id = event.getPointerId(index)
            if (id !in origins) origins[id] = PointF(event.getX(index), event.getY(index))
        }
    }

    private fun checkMotion(event: MotionEvent) {
        if (moved) return
        for (index in 0 until event.pointerCount) {
            val origin = origins[event.getPointerId(index)] ?: continue
            if (hypot(event.getX(index) - origin.x, event.getY(index) - origin.y) > slop) {
                moved = true
                return
            }
        }
    }

    private companion object {
        const val TAP_WINDOW_MS = 320L
    }
}
