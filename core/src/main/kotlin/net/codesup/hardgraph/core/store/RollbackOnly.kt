/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.store

import io.github.oshai.kotlinlogging.KotlinLogging
import java.nio.BufferUnderflowException
import net.codesup.hardgraph.core.InvalidRecordLengthException

private val logger = KotlinLogging.logger("net.codesup.hardgraph.transaction")

/** Tracks an application rollback request and retains the first failure requiring rollback. */
class RollbackOnly {
    private var cause: Throwable? = null
    private var requested = false

    /** Whether application code or a store failure has vetoed commit. */
    val isMarked: Boolean get() = requested || cause != null

    // A business veto can complete normally. A caught storage failure must still surface at commit.
    internal val onlyRequested: Boolean get() = requested && cause == null

    internal fun request() {
        requested = true
    }

    internal fun mark(failure: Throwable) {
        if (cause == null) {
            cause = failure
            logger.error(failure) { "Transaction marked rollback-only after a failure" }
        }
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
        if (!isMarked) return
        rollback()
        throw IllegalStateException("Transaction is rollback-only", cause)
    }
}
