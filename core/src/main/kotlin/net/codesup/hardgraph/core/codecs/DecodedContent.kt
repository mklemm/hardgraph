/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs

/** A decoded content node. Groups retain member order and repetitions retain all occurrences. */
sealed interface DecodedContent {
    /**
     * @property members Decoded children in the order defined by the group descriptor.
     */
    data class Group(val members: List<DecodedContent>) : DecodedContent
    /**
     * @property items Decoded occurrences in stream order. A zero repeat count yields an empty list.
     */
    data class Repeated(val items: List<DecodedContent>) : DecodedContent
}
