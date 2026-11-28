/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.store

/** Byte store able to finish prepared work without its original session or runtime model. */
interface RecoverableByteStore : ByteStore {
    /** Opens a session that supports both local completion and durable prepare. */
    override fun session(): PreparableByteStoreSession

    /** Lists the currently in-doubt branches. */
    fun preparedBranches(): Set<PreparedBranchId>
    /** Durably commits the branch. Returns false if the branch is no longer in doubt. */
    fun commitPrepared(id: PreparedBranchId): Boolean
    /** Durably discards the branch. Returns false if the branch is no longer in doubt. */
    fun rollbackPrepared(id: PreparedBranchId): Boolean
}
