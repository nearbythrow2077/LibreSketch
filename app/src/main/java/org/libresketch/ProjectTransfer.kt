// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import android.util.AtomicFile
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

internal fun AtomicFile.replace(write: (OutputStream) -> Unit) {
    val stream = startWrite()
    try {
        write(stream)
        finishWrite(stream)
    } catch (failure: Throwable) {
        failWrite(stream)
        throw failure
    }
}

internal data class RestoreResult(val restored: Int, val skipped: Int)

/** Never extract archive names to the file system. Each entry is an independent project. */
internal class ProjectTransfer(
    private val cache: File,
    private val file: (String) -> AtomicFile,
    private val validate: (String, InputStream) -> Unit,
) {
    fun export(id: String, output: OutputStream) {
        file(id).openRead().use { it.copyTo(output) }
    }

    fun backup(ids: List<String>, output: OutputStream) {
        require(ids.isNotEmpty() && ids.size <= MAX_ENTRIES)
        ZipOutputStream(output.buffered()).use { zip ->
            zip.setLevel(0) // .lsk is already compressed
            var left = MAX_ARCHIVE
            for (id in ids) {
                zip.putNextEntry(ZipEntry("$id.lsk"))
                file(id).openRead().use { left -= it.copyBounded(zip, minOf(MAX_FILE, left)) }
                zip.closeEntry()
            }
        }
    }

    fun importProject(input: InputStream): String =
        stage(input, MAX_FILE) { install(it) }.second

    private fun <T> stage(input: InputStream, limit: Long, use: (File) -> T): Pair<Long, T> {
        val temp = File.createTempFile("restore", ".tmp", cache)
        try {
            val size = temp.outputStream().use { input.copyBounded(it, limit) }
            return size to use(temp)
        } finally {
            temp.delete()
        }
    }

    private fun install(temp: File): String {
        val id = newId()
        temp.inputStream().use { validate(id, it) }
        file(id).replace { out -> temp.inputStream().use { it.copyTo(out) } }
        return id
    }

    fun restore(input: InputStream): RestoreResult {
        var restored = 0
        var skipped = 0
        var left = MAX_ARCHIVE
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                require(restored + skipped < MAX_ENTRIES)
                // Drain each entry through the same limits, even if its name is unsupported.
                left -= stage(zip, minOf(MAX_FILE, left)) { temp ->
                    try {
                        require(entry.name.endsWith(".lsk", ignoreCase = true))
                        install(temp)
                        restored++
                    } catch (_: Exception) {
                        skipped++
                    }
                }.first
            }
        }
        require(restored + skipped > 0)
        return RestoreResult(restored, skipped)
    }

    private fun InputStream.copyBounded(output: OutputStream, limit: Long): Long {
        val buffer = ByteArray(65536)
        var total = 0L
        while (true) {
            val count = read(buffer)
            if (count < 0) return total
            total += count
            require(total <= limit) { "File exceeds the transfer limit" }
            output.write(buffer, 0, count)
        }
    }

    companion object {
        private const val MAX_ENTRIES = 4096
        private const val MAX_FILE = 512L shl 20
        private const val MAX_ARCHIVE = 8L shl 30
    }
}
