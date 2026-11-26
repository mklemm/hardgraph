/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.meta.persistent

import net.codesup.hardgraph.objectio.store.VersionId

internal data class InheritedField(val declaringLayout: VersionId, val field: StoredPropertyLayout)
