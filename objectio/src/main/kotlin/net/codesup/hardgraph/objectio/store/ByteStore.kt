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

    /** Builds under exclusive access. A replacement keeps the previous contents visible if extraction fails. */
    fun buildIndex(build: IndexBuild, replace: Boolean): Unit = throw UnsupportedOperationException("Secondary indexes unavailable")
    fun dropIndex(name: String): Unit = throw UnsupportedOperationException("Secondary indexes unavailable")

    fun session(): ByteStoreSession
}
