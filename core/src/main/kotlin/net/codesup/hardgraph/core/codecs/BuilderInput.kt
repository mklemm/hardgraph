/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs

import net.codesup.hardgraph.core.meta.persistent.Content
import net.codesup.hardgraph.core.meta.persistent.slots

/**
 * Resolved class arguments and the bound content descriptor, available even for empty payloads.
 *
 * @property typeArguments Resolved arguments of the enclosing class, available even when its payload is empty.
 * @property content Bound slot and group structure for a content payload, or null for other encodings.
 */
data class BuilderInput(
    val typeArguments: List<CodecArgument<*>>,
    val content: Content<CodecArgument<*>>? = null,
) {
    /** Leaf bindings in declaration order, independent of the number of occurrences. */
    val payloadArguments: List<CodecArgument<*>> get() = content?.slots().orEmpty()
}
