/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.meta.TypeRefLayout
import net.codesup.hardgraph.objectio.meta.PropertyLayout
import net.codesup.hardgraph.objectio.codecs.ObjectBuilder
import java.lang.reflect.Array
import java.util.IdentityHashMap
import kotlin.reflect.KClass
import kotlin.reflect.full.cast
import kotlin.reflect.full.primaryConstructor

/**
 * Accumulates decoded elements or map entries and materializes the array or collection requested
 * by the layout.
 */
class InlineSequenceObjectBuilder<T : Any>(private val kClass: KClass<T>) : ObjectBuilder<T> {
    private val elements = DecodedSequenceElements()
    private val entries: MutableMap<Any?, Any?> =
        if (kClass == IdentityHashMap::class) IdentityHashMap() else DecodedMapEntries()

    override fun mapEntry(key: Any?, value: Any?) {
        require(!entries.containsKey(key)) { "Duplicate map key $key" }
        entries[key] = value
    }

    override fun <V : Any> propertyValue(propertyLayout: PropertyLayout<in T, V>, value: V?) {
        error("Inline sequence builders accept only the synthetic contents property")
    }

    override fun <E: Any> elementValue(propertyLayout: TypeRefLayout<in T, E>, element: E?) {
        elements.add(element)
    }

    internal fun setElementClass(elementClass: KClass<*>) {
        elements.elementClass = elementClass
    }

    internal fun setMapKeyClass(keyClass: KClass<*>) {
        (entries as? DecodedMapEntries)?.keyClass = keyClass
    }

    override fun build(): T {
        standardMapFactories[kClass]?.let { return kClass.cast(it(entries)) }
        standardSequenceFactories[kClass]?.let { return kClass.cast(it(elements)) }
        return when {
            kClass.java.isArray -> {
                val array = Array.newInstance(kClass.java.componentType, elements.size)
                elements.forEachIndexed { index, value -> Array.set(array, index, value) }
                kClass.cast(array)
            }
            else -> requireNotNull(kClass.primaryConstructor) {
                "Sequence type ${kClass.qualifiedName} requires a primary constructor"
            }.call(if (Map::class.java.isAssignableFrom(kClass.java)) entries else elements)
        }
    }
}
