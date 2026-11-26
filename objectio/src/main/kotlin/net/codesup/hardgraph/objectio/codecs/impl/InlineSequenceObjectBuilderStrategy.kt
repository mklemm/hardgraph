/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.meta.ProviderId
import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.codecs.ObjectBuilder
import net.codesup.hardgraph.objectio.codecs.ObjectBuilderFactory
import net.codesup.hardgraph.objectio.codecs.ObjectBuilderStrategy
import java.util.*
import kotlin.reflect.KClass
import kotlin.reflect.KProperty1

/**
 * Supplies builders that reconstruct collection contents directly from decoded elements or
 * entries.
 */
object InlineSequenceObjectBuilderStrategy : ObjectBuilderStrategy {
    override fun <T : Any> factory(kClass: KClass<T>): ObjectBuilderFactory<T> {
        return object : ObjectBuilderFactory<T> {
            override val providerId: ProviderId? get() = null
            override fun objectBuilder(classLayout: ClassLayout<T>): ObjectBuilder<T> =
                if (Map::class.java.isAssignableFrom(kClass.java)) InlineMapObjectBuilder(kClass)
                else InlineSequenceObjectBuilder(kClass)

            override fun resolveProperties(): Set<KProperty1<T, *>> {
                return emptySet()
            }
        }
    }
}

