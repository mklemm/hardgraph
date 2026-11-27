/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.store

/** Supplies a backend with the definition and a revision reader for one exclusive index build. */
class IndexBuild internal constructor(
    val name: String,
    val definition: (current: IndexDefinition?) -> IndexDefinition,
    val extractor: (IndexDefinition, ByteStoreSession) -> (VersionId, StoredObject) -> Set<IndexKey>,
)
