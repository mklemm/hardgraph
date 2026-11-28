/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.meta

import java.util.UUID

/**
 * Identifies a persistent declaration across revisions of its declaring class.
 *
 * @property declaringHistory Class history that owns the persistent property declaration, including when the field is inherited.
 * @property localId Identity of the declaration within that history, preserved across renames.
 */
data class PropertyId(val declaringHistory: UUID, val localId: UUID)
