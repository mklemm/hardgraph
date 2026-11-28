/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core

/** A locally owned session with explicit transaction completion or a scoped [invoke] operation. */
interface Session : ScopedSession, AutoCloseable {
    /** Commits pending graph and metadata changes together. A rollback-only transaction rejects the commit. */
    fun commit()
    /** Discards all pending changes in this transaction. */
    fun rollback()

    /**
     * Runs [block] with data access to this session, commits on normal return unless rollback was requested,
     * and closes the session. An explicit rollback request preserves the block’s return value.
     * An exception escaping [block] rolls back the transaction. Commit failures propagate to the caller.
     */
    override operator fun <T> invoke(block: SessionAccess.() -> T): T
}
