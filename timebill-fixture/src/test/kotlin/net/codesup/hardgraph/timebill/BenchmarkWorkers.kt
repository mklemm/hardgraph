/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.timebill

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.system.measureNanoTime

/** Runs a timed phase with all workers ready before the common start signal. */
internal class BenchmarkWorkers(val count: Int) : AutoCloseable {
    private val executor = Executors.newFixedThreadPool(count)

    fun <T> run(action: (Int) -> T): Pair<List<T>, Long> {
        val ready = CountDownLatch(count)
        val start = CountDownLatch(1)
        val tasks = List(count) { worker ->
            executor.submit<T> {
                ready.countDown()
                start.await()
                action(worker)
            }
        }
        ready.await()
        val results: List<T>
        val elapsed = measureNanoTime {
            start.countDown()
            results = tasks.map { it.get() }
        }
        return results to elapsed
    }

    override fun close() {
        executor.close()
    }
}
