/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.store

import java.nio.BufferUnderflowException
import net.codesup.hardgraph.core.InvalidRecordLengthException

/** Retains the first failure requiring rollback for the lifetime of a byte-store transaction. */
class RollbackOnly {
    private var cause: Throwable? = null
    /** Whether a failure has made commit impossible for this transaction. */
    val isMarked: Boolean get() = cause != null

    internal fun mark(failure: Throwable) {
        if (cause == null) cause = failure
    }

    internal inline fun <T> graphWrite(action: () -> T): T {
        try {
            return action()
        } catch (failure: Throwable) {
            mark(failure)
            throw failure
        }
    }

    /** Marks malformed record framing as a transaction failure and preserves the decoding exception. */
    fun <T> readRecord(read: () -> T): T = try {
        read()
    } catch (failure: BufferUnderflowException) {
        mark(failure)
        throw failure
    } catch (failure: InvalidRecordLengthException) {
        mark(failure)
        throw failure
    }

    /** Discards all pending work and rejects commit if the transaction was marked rollback-only. */
    fun checkCommit(rollback: () -> Unit) {
        val failure = cause ?: return
        rollback()
        throw IllegalStateException("Transaction is rollback-only", failure)
    }
}
