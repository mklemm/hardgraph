/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs

import kotlin.reflect.KClass

/**
 * Selects the codec factory for a JVM class during layout construction.
 *
 * @author Mirko Klemm 2026-11-21
 *
 */
interface CodecStrategy {
    fun <T : Any> factory(kClass: KClass<T>):CodecFactory<T>
}
