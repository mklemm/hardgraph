/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.store

import java.util.UUID
import net.codesup.hardgraph.objectio.meta.ProviderId

/** Persistent contract for a named non-unique equality index covering every revision of one layout history. */
data class IndexDefinition(val name: String, val targetHistory: UUID, val extractor: ProviderId, val keyFormat: ProviderId) {
    init { require(name.isNotBlank()) }
}
