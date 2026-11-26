/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs

/** A decoded content node. Groups retain member order and repetitions retain all occurrences. */
sealed interface DecodedContent {
    data class Group(val members: List<DecodedContent>) : DecodedContent
    data class Repeated(val items: List<DecodedContent>) : DecodedContent
}
