/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.meta.persistent.Content
import net.codesup.hardgraph.objectio.meta.persistent.slots

/** Resolved class arguments and the bound content descriptor, available even for empty payloads. */
data class BuilderInput(
    val typeArguments: List<CodecArgument<*>>,
    val content: Content<CodecArgument<*>>? = null,
) {
    /** Leaf bindings in declaration order, independent of the number of occurrences. */
    val payloadArguments: List<CodecArgument<*>> get() = content?.slots().orEmpty()
}
