/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs.impl

import kotlin.reflect.KClass
import net.codesup.hardgraph.objectio.codecs.ObjectBuilderFactory
import net.codesup.hardgraph.objectio.codecs.ObjectBuilderStrategy
import net.codesup.hardgraph.objectio.meta.ProviderId

/** Selects property setter construction for ordinary classes and preserves Kotlin singletons. */
class PropertySetterObjectBuilderStrategy : ObjectBuilderStrategy {
    override fun <T : Any> factory(kClass: KClass<T>): ObjectBuilderFactory<T> =
        SingletonObjectBuilderFactory.forClass(kClass) ?: PropertySetterObjectBuilderFactory(kClass)

    companion object {
        val providerId = ProviderId("hardgraph.property-setter")
    }
}
