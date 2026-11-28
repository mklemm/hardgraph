/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs.impl

import net.codesup.hardgraph.core.meta.ProviderId
import net.codesup.hardgraph.core.codecs.BuilderValue
import net.codesup.hardgraph.core.codecs.ObjectBuilder
import net.codesup.hardgraph.core.codecs.ObjectBuilderFactory
import net.codesup.hardgraph.core.meta.ClassLayout
import kotlin.reflect.KClass
import kotlin.reflect.KProperty1
import net.codesup.hardgraph.core.meta.singletonInstance

/**
 * Builds a decoded Kotlin object by returning its existing singleton instance.
 *
 * @param instance Existing singleton returned when decoding this type.
 */
class SingletonObjectBuilderFactory<T : Any>(private val instance: T) : ObjectBuilderFactory<T> {
    override val providerId: ProviderId? get() = null
    override fun resolveProperties(): Set<KProperty1<T, *>> = emptySet()

    override fun objectBuilder(classLayout: ClassLayout<T>): ObjectBuilder<T> =
        object : ObjectBuilder<T> {
            override fun accept(value: BuilderValue<T>) = error("Singletons do not accept values")

            override fun build(): T = instance
        }

    internal companion object {
        fun <T : Any> forClass(kClass: KClass<T>): SingletonObjectBuilderFactory<T>? =
            kClass.singletonInstance()?.let(::SingletonObjectBuilderFactory)
    }
}
