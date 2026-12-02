/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */
package net.codesup.hardgraph.mvstore

import net.codesup.hardgraph.core.store.StoredObject

/** Provides the MVStore binary prefix for inspecting a loaded object revision. */
interface MVStoreRecordHeaders {
    /** Encodes the record header using the provider's on-disk format. */
    fun recordHeader(record: StoredObject): ByteArray
}
