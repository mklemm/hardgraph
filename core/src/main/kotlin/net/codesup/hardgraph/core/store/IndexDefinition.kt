/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.store

import java.util.UUID
import net.codesup.hardgraph.core.meta.ProviderId

/**
 * Persistent contract for a named non-unique equality index covering every revision of one layout history.
 *
 * @property name Logical name used to look up and administer the index.
 * @property targetHistory Class layout history whose object revisions are indexed.
 * @property extractor Provider identity used to derive keys for each object revision.
 * @property keyFormat Provider identity defining the canonical encoding of lookup keys.
 */
data class IndexDefinition(val name: String, val targetHistory: UUID, val extractor: ProviderId, val keyFormat: ProviderId) {
    init { require(name.isNotBlank()) }
}
