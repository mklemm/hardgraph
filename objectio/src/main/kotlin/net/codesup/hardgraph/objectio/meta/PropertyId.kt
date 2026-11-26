/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.meta

import java.util.UUID

/** Identifies a persistent declaration across revisions of its declaring class. */
data class PropertyId(val declaringHistory: UUID, val localId: UUID)
