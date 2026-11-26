/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.store

/**
 * Provides access to raw object and metadata records and opens transactional sessions for the
 * selected partition.
 */
interface ByteStore: ByteStoreSession {
    fun session(partition:StorePartition = StorePartition.Objects): ByteStoreSession
}
