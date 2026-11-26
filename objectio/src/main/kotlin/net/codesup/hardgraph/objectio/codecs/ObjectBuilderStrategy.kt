/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.meta.ClassLayout
import kotlin.reflect.KClass

/**
 * Selects an object-builder factory for a JVM class during registry configuration.
 *
 * @author Mirko Klemm 2026-11-21
 *
 */
interface ObjectBuilderStrategy {
    fun <T: Any> factory(kClass: KClass<T>): ObjectBuilderFactory<T>
}

