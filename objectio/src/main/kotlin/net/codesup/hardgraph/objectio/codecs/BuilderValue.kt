/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.meta.PropertyLayout

/** One property or one complete embedded item supplied to an object builder. */
sealed interface BuilderValue<P : Any> {
    data class Property<P : Any, T : Any>(val layout: PropertyLayout<in P, T>, val decoded: DecodedValue<T>) : BuilderValue<P>

    /** One outer occurrence, including the boundaries of all nested groups and repetitions. */
    data class Embedded<P : Any>(val content: DecodedContent) : BuilderValue<P>
}
