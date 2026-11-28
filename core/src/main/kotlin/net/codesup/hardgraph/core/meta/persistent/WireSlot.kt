/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.meta.persistent

import net.codesup.hardgraph.core.meta.TypeKind
import net.codesup.hardgraph.core.meta.TypeRefTarget

/**
 * Concrete inline targets identify wire layouts. A concrete object reference carries only an ID.
 *
 * @property target Inline wire layout or generic target. A concrete object reference omits its target here.
 * @property nullable Whether this slot permits an absent value.
 * @property kind Physical storage rule, or null for an unresolved binding.
 * @property arguments Nested generic wire slots in positional order.
 */
data class WireSlot(val target: TypeRefTarget?, val nullable: Boolean, val kind: TypeKind?, val arguments: List<WireSlot>)
