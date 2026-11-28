/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.store

/**
 * Supplies a backend with the definition and a revision reader for one index build.
 *
 * @property name Logical name of the index to build or replace.
 * @property definition Resolves the new definition from the current definition, or from null for initial creation.
 * @property publishSchema Publishes schema dependencies using the supplied storage transaction.
 * @property extractor Binds a revision-local key extractor to the index definition and read session.
 */
class IndexBuild internal constructor(
    val name: String,
    val definition: (current: IndexDefinition?) -> IndexDefinition,
    val publishSchema: (IndexDefinition, ByteStoreSession) -> Unit,
    val extractor: (IndexDefinition, ByteStoreSession) -> (VersionId, StoredObject) -> Set<IndexKey>,
)
