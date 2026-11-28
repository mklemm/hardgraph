/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.store

/** Optional session capability for preparing a branch for later completion by its byte store. */
interface PreparableByteStoreSession : ByteStoreSession {
    /** Ends this session. Returns true after a durable prepare, or false for completed read-only work. */
    fun prepare(id: PreparedBranchId): Boolean
}
