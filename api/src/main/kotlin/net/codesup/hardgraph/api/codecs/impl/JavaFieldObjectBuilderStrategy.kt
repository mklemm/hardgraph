/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.api.codecs.impl

import kotlin.reflect.KClass
import net.codesup.hardgraph.api.codecs.ObjectBuilderFactory
import net.codesup.hardgraph.api.codecs.ObjectBuilderStrategy
import net.codesup.hardgraph.api.meta.ProviderId

/** Selects direct field construction for ordinary classes and preserves Kotlin singletons. */
class JavaFieldObjectBuilderStrategy : ObjectBuilderStrategy {
    override fun <T : Any> factory(kClass: KClass<T>): ObjectBuilderFactory<T> =
        SingletonObjectBuilderFactory.forClass(kClass) ?: JavaFieldObjectBuilderFactory(kClass)

    companion object {
        /** Stable provider identity for reopening layouts that select field-based construction. */
        val providerId = ProviderId("hardgraph.java-field")
    }
}
