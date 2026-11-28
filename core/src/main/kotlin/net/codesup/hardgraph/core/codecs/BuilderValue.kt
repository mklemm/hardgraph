/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs

import net.codesup.hardgraph.core.meta.PropertyLayout

/** One property or one complete embedded item supplied to an object builder. */
sealed interface BuilderValue<P : Any> {
    /**
     * @property layout Property binding that identifies the destination on the object being built.
     * @property decoded Slot binding and value read for this property.
     */
    data class Property<P : Any, T : Any>(val layout: PropertyLayout<in P, T>, val decoded: DecodedValue<T>) : BuilderValue<P>

    /**
     * One outer occurrence, including the boundaries of all nested groups and repetitions.
     *
     * @property content One outer occurrence, preserving nested group and repeat boundaries.
     */
    data class Embedded<P : Any>(val content: DecodedContent) : BuilderValue<P>
}
