/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.mvstore

import net.codesup.hardgraph.core.store.ByteStoreOptions

/** File settings for the MVStore provider. Disabling [forceOnCommit] can lose recent commits after a power failure. */
data class MVStoreOptions(
    val pageSplitSizeBytes: Int = DEFAULT_PAGE_SPLIT_SIZE,
    val forceOnCommit: Boolean = true,
) : ByteStoreOptions {
    init {
        require(pageSplitSizeBytes > 0) { "pageSplitSizeBytes must be a positive Int" }
    }

    companion object {
        const val DEFAULT_PAGE_SPLIT_SIZE = 16 * 1024
    }
}
