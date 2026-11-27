/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.store

/**
 * Opens transactions spanning object and metadata records. Each record operation selects its partition.
 */
interface ByteStore: AutoCloseable {
    /** Waits for open sessions, collects unreachable object revisions atomically and returns their count. */
    fun collectGarbage(): Long

    fun session(): ByteStoreSession
}
