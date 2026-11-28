/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.store

import net.codesup.hardgraph.core.DataSource
import net.codesup.hardgraph.core.meta.persistent.StoredClassLayoutStructure

/**
 * Immutable revision metadata and a fresh bounded payload cursor for a binary index extractor.
 *
 * @property id Exact object revision for which the extractor produces keys.
 * @property type Stored layout revision and concrete generic arguments from the record header.
 * @property layout Persistent class descriptor for interpreting this exact payload.
 * @property hardReferences Outgoing exact-revision references listed in the record header, including repeated occurrences.
 * @property payload Fresh cursor bounded to this record's payload bytes.
 */
class BinaryIndexInput internal constructor(
    val id: VersionId,
    val type: StoredType,
    val layout: StoredClassLayoutStructure,
    val hardReferences: List<VersionId>,
    val payload: DataSource,
)
