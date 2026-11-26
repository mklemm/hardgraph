/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.codecs.ObjectBuilderFactory
import net.codesup.hardgraph.objectio.codecs.ObjectBuilderStrategy
import kotlin.reflect.KClass

/**
 * Selects singleton construction for Kotlin objects and primary-constructor construction for
 * other classes.
 *
 * @author Mirko Klemm 2026-11-21
 *
 */
class ValueConstructorObjectBuilderStrategy : ObjectBuilderStrategy {
    override fun <T : Any> factory(kClass: KClass<T>): ObjectBuilderFactory<T> =
        SingletonObjectBuilderFactory.forClass(kClass) ?: ValueConstructorObjectBuilderFactory(kClass)

}
