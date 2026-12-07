// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import android.graphics.Path
import android.graphics.Region
import kotlin.math.floor
import kotlin.math.roundToInt

internal class SelectionGesture(
    private val tool: SelectionTool,
    private val start: Point,
    private val width: Int,
    private val height: Int,
    private val region: Region?,
) {
    private var last = start
    private var lassoPoints = 1
    val outline = Path().apply { if (tool == SelectionTool.Lasso) moveTo(start.x, start.y) }
    var offsetX = 0
        private set
    var offsetY = 0
        private set
    val canMove: Boolean = tool == SelectionTool.MoveOutline &&
        region?.contains(floor(start.x).toInt(), floor(start.y).toInt()) == true

    fun update(end: Point) {
        when (tool) {
            SelectionTool.Lasso -> if (end != last && lassoPoints < 16_384) {
                outline.lineTo(end.x, end.y)
                lassoPoints++
            }
            SelectionTool.Rectangle, SelectionTool.Ellipse -> {
                val left = minOf(start.x, end.x)
                val top = minOf(start.y, end.y)
                val right = maxOf(start.x, end.x)
                val bottom = maxOf(start.y, end.y)
                outline.rewind()
                if (tool == SelectionTool.Rectangle) outline.addRect(left, top, right, bottom, Path.Direction.CW)
                else outline.addOval(left, top, right, bottom, Path.Direction.CW)
            }
            SelectionTool.MoveOutline -> if (canMove && region != null) {
                val bounds = region.bounds
                offsetX = (end.x - start.x).roundToInt().coerceIn(-bounds.left, width - bounds.right)
                offsetY = (end.y - start.y).roundToInt().coerceIn(-bounds.top, height - bounds.bottom)
            }
            SelectionTool.Magic -> Unit
        }
        last = end
    }

    fun finish(): Region? {
        if (tool == SelectionTool.MoveOutline) {
            val existing = region ?: return null
            return if (canMove && (offsetX != 0 || offsetY != 0)) Region(existing).apply { translate(offsetX, offsetY) }
            else null
        }
        if (tool == SelectionTool.Lasso && lassoPoints < 3) return null
        if (tool == SelectionTool.Lasso) outline.close()
        return Region().apply { setPath(outline, Region(0, 0, width, height)) }.takeUnless { it.isEmpty }
    }
}
