/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.meta.persistent

import net.codesup.hardgraph.core.store.VersionId

/** A field in wire order, with its exact declaring layout and substituted codec type. */
internal data class ResolvedProperty(val declaringLayout: VersionId, val field: StoredPropertyLayout)
