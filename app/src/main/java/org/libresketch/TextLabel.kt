// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.graphics.withMatrix
import kotlin.math.ceil

internal enum class Lettering(val label: String, val family: String) {
    Sans("Sans", "sans-serif"), Serif("Serif", "serif"), Mono("Mono", "monospace"),
    Condensed("Condensed", "sans-serif-condensed"), Script("Script", "cursive"), Casual("Casual", "casual"),
}

internal enum class Justification(val alignment: Layout.Alignment) {
    Start(Layout.Alignment.ALIGN_NORMAL), Center(Layout.Alignment.ALIGN_CENTER), End(Layout.Alignment.ALIGN_OPPOSITE),
}

internal const val MAX_TEXT_LENGTH = 2000

internal data class TextLabel(
    val content: String,
    val font: Lettering,
    val size: Int,
    val color: Int,
    val bold: Boolean,
    val italic: Boolean,
    val underline: Boolean,
    val strike: Boolean,
    val align: Justification,
    val wrapWidth: Int,
) {
    init {
        require(content.isNotBlank() && content.length <= MAX_TEXT_LENGTH)
        require(size in 4..512 && wrapWidth in 1..MAX_CANVAS_SIDE)
    }

    private val layout by lazy {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            textSize = size.toFloat()
            color = this@TextLabel.color
            val style = (if (bold) Typeface.BOLD else 0) or (if (italic) Typeface.ITALIC else 0)
            typeface = Typeface.create(font.family, style)
            isFakeBoldText = bold && !typeface.isBold
            textSkewX = if (italic && !typeface.isItalic) -0.25f else 0f
            isUnderlineText = underline
            isStrikeThruText = strike
        }
        val width = ceil(Layout.getDesiredWidth(content, paint)).toInt().coerceIn(1, wrapWidth)
        StaticLayout.Builder.obtain(content, 0, content.length, paint, width)
            .setAlignment(align.alignment).setIncludePad(true).build()
    }

    private fun matrix(drawing: Drawing, placement: ImagePlacement) = Matrix().apply {
        setTranslate(-layout.width / 2f, -layout.height / 2f)
        postScale(if (placement.flipped) -placement.scale else placement.scale, placement.scale)
        postRotate(placement.rotation)
        postTranslate(placement.centerX * drawing.width, placement.centerY * drawing.height)
    }

    fun bounds(drawing: Drawing, placement: ImagePlacement): RectF {
        val box = RectF(0f, 0f, layout.width.toFloat(), layout.height.toFloat())
        matrix(drawing, placement).mapRect(box)
        return box
    }

    fun draw(canvas: Canvas, drawing: Drawing, placement: ImagePlacement) {
        canvas.withMatrix(matrix(drawing, placement)) {
            synchronized(layout) { layout.draw(this) }
        }
    }
}
