// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import java.util.concurrent.PriorityBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** Serialize AtomicFile access and preserve FIFO order within each priority. */
internal object StudioQueue {
    private val sequence = AtomicLong()
    private val worker = ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, PriorityBlockingQueue())
    private class Job(val preview: Boolean, val work: () -> Unit) : Runnable, Comparable<Job> {
        val order = sequence.getAndIncrement()
        override fun compareTo(other: Job) = compareValuesBy(this, other, Job::preview, Job::order)
        override fun run() = work()
    }
    fun execute(preview: Boolean = false, work: () -> Unit) = worker.execute(Job(preview, work))
}
