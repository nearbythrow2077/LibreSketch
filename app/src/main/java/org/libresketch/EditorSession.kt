// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import android.graphics.Region
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Main-thread state. Only the latest edit queued behind a write needs to reach disk. */
internal class Autosave(
    private val write: (Drawing, Boolean, (Result<Unit>) -> Unit) -> Unit,
    private val onFailure: () -> Unit,
    private val onClose: () -> Unit,
) {
    private var snapshotPending = true
    private var pending: Drawing? = null
    private var closing = false
    var saving by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set

    fun begin() {
        check(!saving)
        snapshotPending = true
        closing = false
        failed = false
    }

    fun leave(drawing: Drawing) {
        closing = true
        if (failed) save(drawing) else if (!saving) onClose()
    }

    fun save(drawing: Drawing) {
        if (saving) {
            pending = drawing
            return
        }
        saving = true
        failed = false
        write(drawing, snapshotPending) { result ->
            if (result.isSuccess) snapshotPending = false
            saving = false
            val latest = pending
            pending = null
            when {
                latest != null -> save(latest)
                result.isFailure -> {
                    failed = true
                    closing = false
                    onFailure()
                }
                closing -> onClose()
            }
        }
    }
}

internal class SelectionState {
    private var request = 0L
    var region by mutableStateOf<Region?>(null)
        private set
    var draft by mutableStateOf<PlacementDraft?>(null)
    var busy by mutableStateOf(false)
        private set

    fun combine(incoming: Region, mode: SelectionCombine) {
        clearPending()
        region = combinedSelection(region, incoming, mode)
    }

    fun invert(drawing: Drawing) {
        val selected = region ?: return
        val complement = Region(0, 0, drawing.width, drawing.height).apply { op(selected, Region.Op.DIFFERENCE) }
        combine(complement, SelectionCombine.Replace)
    }

    fun start(): Long {
        busy = true
        return ++request
    }

    fun finish(token: Long): Boolean {
        if (token != request) return false
        busy = false
        return true
    }

    private fun clearPending() {
        request++
        busy = false
        draft = null
    }

    fun clear() {
        clearPending()
        region = null
    }
}
