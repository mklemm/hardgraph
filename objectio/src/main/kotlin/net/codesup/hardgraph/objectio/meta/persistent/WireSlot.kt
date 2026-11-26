/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.meta.persistent

import net.codesup.hardgraph.objectio.meta.TypeKind
import net.codesup.hardgraph.objectio.meta.TypeRefTarget

/** Concrete inline targets identify wire layouts. A concrete object reference carries only an ID. */
data class WireSlot(val target: TypeRefTarget?, val nullable: Boolean, val kind: TypeKind?, val arguments: List<WireSlot>)
