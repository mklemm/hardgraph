/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.store

import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.meta.persistent.StoredClassLayoutStructure

/** Immutable revision metadata and a fresh bounded payload cursor for a binary index extractor. */
class BinaryIndexInput internal constructor(
    val id: VersionId,
    val type: StoredType,
    val layout: StoredClassLayoutStructure,
    val hardReferences: List<VersionId>,
    val payload: DataSource,
)
