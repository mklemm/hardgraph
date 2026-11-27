/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.api.codecs

import net.codesup.hardgraph.api.meta.ClassLayout
import kotlin.reflect.KClass

/**
 * Selects an object-builder factory for a JVM class during registry configuration.
 *
 * @author Mirko Klemm 2026-11-21
 *
 */
interface ObjectBuilderStrategy {
    /** Selects the factory that constructs instances of [kClass] during decoding. */
    fun <T: Any> factory(kClass: KClass<T>): ObjectBuilderFactory<T>
}

