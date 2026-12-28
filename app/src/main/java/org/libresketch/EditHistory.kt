// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import android.graphics.Bitmap
import java.util.IdentityHashMap

/** Budget only pixels kept alive by history. Layers often share the same bitmap. */
internal class EditHistory(
    private val budget: Long = minOf(96L shl 20, Runtime.getRuntime().maxMemory() / 5),
) {
    private val undo = ArrayDeque<Drawing>()
    private val redo = ArrayDeque<Drawing>()
    val canUndo get() = undo.isNotEmpty()
    val canRedo get() = redo.isNotEmpty()

    fun clear() {
        undo.clear()
        redo.clear()
    }

    fun record(current: Drawing, next: Drawing) {
        redo.clear()
        push(undo, current, next)
    }

    fun undo(current: Drawing) = undo.removeLastOrNull()?.also { push(redo, current, it) }
    fun redo(current: Drawing) = redo.removeLastOrNull()?.also { push(undo, current, it) }

    private fun push(stack: ArrayDeque<Drawing>, current: Drawing, next: Drawing) {
        stack.addLast(current)
        if (stack.size > 48) stack.removeFirst()
        trim(next)
    }

    private fun trim(next: Drawing) {
        val seen = IdentityHashMap<Bitmap, Boolean>()
        fun bytes(drawing: Drawing) = drawing.layers.sumOf { layer ->
            val image = layer.image
            if (image == null || seen.put(image, true) != null) 0L else image.allocationByteCount.toLong()
        }
        bytes(next)
        var remaining = budget
        // Keep the nearest edit on each side before considering older snapshots.
        for (distance in 1..maxOf(undo.size, redo.size)) {
            for (entries in listOf(undo, redo)) {
                if (distance > entries.size) continue
                val cost = bytes(entries[entries.size - distance])
                if (cost > remaining) {
                    while (entries.size >= distance) entries.removeFirst()
                    // Discarded entries may have shared images with the opposite stack.
                    trim(next)
                    return
                }
                remaining -= cost
            }
        }
    }
}
