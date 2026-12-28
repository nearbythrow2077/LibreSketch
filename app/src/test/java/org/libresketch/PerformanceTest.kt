// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import android.graphics.Bitmap
import android.graphics.Color
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.system.measureNanoTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PerformanceTest {
    @Test fun foregroundJobsPassQueuedPreviewsAndPreserveOrder() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val done = CountDownLatch(4)
        val order = mutableListOf<Int>()
        StudioQueue.execute {
            started.countDown()
            release.await(10, TimeUnit.SECONDS)
        }
        assertTrue(started.await(10, TimeUnit.SECONDS))
        for (i in listOf(1, 2, 3, 4)) StudioQueue.execute(preview = i % 2 == 1) {
            order.add(i)
            done.countDown()
        }
        release.countDown()
        assertTrue(done.await(10, TimeUnit.SECONDS))
        assertEquals(listOf(2, 4, 1, 3), order)
    }

    @Test fun measureCachesAndRendering() {
        val context = RuntimeEnvironment.getApplication()
        val store = ProjectStore(context)
        val bitmap = Bitmap.createBitmap(1024, 1024, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.MAGENTA)
        val strokes = List(100) { row ->
            Stroke(Brush(width = 3f), List(100) { Point(it * 10f, row * 10f) })
        }
        val drawing = Drawing(title = "Benchmark", width = 1024, height = 1024,
            layers = listOf(Layer(image = bitmap, strokes = strokes)))
        fun median(name: String, action: () -> Unit) {
            action()
            val samples = List(5) { measureNanoTime(action) }.sorted()
            println("$name median (microseconds) ${samples[2] / 1000}")
        }
        median("Cold save") { ProjectStore(context).save(drawing) }
        median("Cached save") { store.save(drawing) }
        median("Cold thumbnail") { ProjectStore(context).thumbnail(drawing.id) }
        median("Cached thumbnail") { store.thumbnail(drawing.id) }
        median("Render 10,000 points") { DrawingRenderer().bitmap(drawing, 1024).recycle() }
        assertTrue(store.load(drawing.id).layers.single().image!!.sameAs(bitmap))
        assertEquals(256, store.thumbnail(drawing.id).width)
    }
}
