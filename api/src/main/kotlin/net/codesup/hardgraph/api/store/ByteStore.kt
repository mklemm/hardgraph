/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.api.store

/**
 * Opens transactions spanning object and metadata records. Each record operation selects its partition.
 */
interface ByteStore: AutoCloseable {
    /** Waits for open sessions, collects unreachable object revisions atomically and returns their count. */
    fun collectGarbage(): Long

    /** Publishes a complete index atomically. The previous definition survives a failed replacement. */
    fun buildIndex(build: IndexBuild, replace: Boolean): Unit = throw UnsupportedOperationException("Secondary indexes unavailable")
    fun dropIndex(name: String): Unit = throw UnsupportedOperationException("Secondary indexes unavailable")

    /** Reads a committed overview of the object, schema and active index data. */
    fun statistics(): StoreStatistics = throw UnsupportedOperationException("Store statistics unavailable")

    fun session(): ByteStoreSession
}
