/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.meta.ProviderId
import net.codesup.hardgraph.objectio.store.VersionId
import net.codesup.hardgraph.objectio.codecs.CodecContext
import net.codesup.hardgraph.objectio.codecs.ObjectBuilder
import net.codesup.hardgraph.objectio.codecs.ObjectBuilderFactory
import net.codesup.hardgraph.objectio.codecs.inlineObjectId
import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.PropertyLayout
import net.codesup.hardgraph.objectio.meta.TypeRefLayout
import kotlin.reflect.KClass
import kotlin.reflect.KProperty1
import net.codesup.hardgraph.objectio.meta.singletonInstance

/** Builds a decoded Kotlin object by returning its existing singleton instance. */
class SingletonObjectBuilderFactory<T : Any>(private val instance: T) : ObjectBuilderFactory<T> {
    override val providerId: ProviderId? get() = null
    override fun resolveProperties(): Set<KProperty1<T, *>> = emptySet()

    override fun objectBuilder(classLayout: ClassLayout<T>, codecContext: CodecContext, id: VersionId): ObjectBuilder<T> =
        object : ObjectBuilder<T> {
            override fun <V : Any> propertyValue(propertyLayout: PropertyLayout<in T, V>, value: V?) {
                error("Singletons do not accept property values")
            }

            override fun <E : Any> elementValue(propertyLayout: TypeRefLayout<in T, E>, element: E?) {
                error("Singletons do not accept elements")
            }

            override fun build(): T {
                if (id != inlineObjectId) classLayout.identityManager.assignId(instance, id)
                return instance
            }
        }

    internal companion object {
        fun <T : Any> forClass(kClass: KClass<T>): SingletonObjectBuilderFactory<T>? =
            kClass.singletonInstance()?.let(::SingletonObjectBuilderFactory)
    }
}
