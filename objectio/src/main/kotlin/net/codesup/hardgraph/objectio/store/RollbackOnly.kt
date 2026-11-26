/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.store

/** Retains the first failed graph write for the lifetime of a byte-store transaction. */
class RollbackOnly {
    private var cause: Throwable? = null
    val isMarked: Boolean get() = cause != null

    internal inline fun <T> graphWrite(action: () -> T): T {
        try {
            return action()
        } catch (failure: Throwable) {
            if (cause == null) cause = failure
            throw failure
        }
    }

    /** Discards all pending work and rejects commit if an encoding failed. */
    fun checkCommit(rollback: () -> Unit) {
        val failure = cause ?: return
        rollback()
        throw IllegalStateException("Transaction is rollback-only after a failed graph write", failure)
    }
}
