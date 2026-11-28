/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.mvstore

import net.codesup.hardgraph.core.store.TypedByteStoreFactory
import java.nio.file.Path

/** Opens an MVStore file with optional page-split and commit durability settings. */
class MVStoreByteStoreFactory : TypedByteStoreFactory<MVStoreOptions> {
    override val optionsType = MVStoreOptions::class.java

    override fun open(path: Path): MVStoreByteStore = MVStoreByteStore(path)

    override fun open(path: Path, options: MVStoreOptions): MVStoreByteStore =
        MVStoreByteStore(path, options.pageSplitSizeBytes, options.forceOnCommit)

    override fun open(path: Path, options: Map<String, String>): MVStoreByteStore {
        val unknown = options.keys - setOf("pageSplitSizeBytes", "forceOnCommit")
        require(unknown.isEmpty()) { "Unknown MVStore options: $unknown" }
        val pageSize = options["pageSplitSizeBytes"]?.let {
            requireNotNull(it.toIntOrNull()) { "pageSplitSizeBytes must be a positive Int" }
        } ?: MVStoreOptions.DEFAULT_PAGE_SPLIT_SIZE
        val force = options["forceOnCommit"]?.let {
            requireNotNull(it.toBooleanStrictOrNull()) { "forceOnCommit must be true or false" }
        } ?: true
        return open(path, MVStoreOptions(pageSize, force))
    }
}
