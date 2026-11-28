/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.store

import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean

/** Coordinates shared session lifetimes and exclusive maintenance, including sessions ended on another thread. */
class StoreMaintenance {
    private val permits = Semaphore(Int.MAX_VALUE, true)

    /**
     * Opens a session under a shared permit. The session must invoke the supplied callback when it ends to
     * release the permit.
     */
    fun <T> openSession(open: (onEnd: () -> Unit) -> T): T {
        permits.acquire()
        val active = AtomicBoolean(true)
        val end = { if (active.getAndSet(false)) permits.release() }
        try {
            return open(end)
        } catch (failure: Throwable) {
            end()
            throw failure
        }
    }

    /** Waits for open sessions to end, runs [action] with exclusive access, and returns its result. */
    fun <T> exclusive(action: () -> T): T {
        permits.acquire(Int.MAX_VALUE)
        try {
            return action()
        } finally {
            permits.release(Int.MAX_VALUE)
        }
    }
}
