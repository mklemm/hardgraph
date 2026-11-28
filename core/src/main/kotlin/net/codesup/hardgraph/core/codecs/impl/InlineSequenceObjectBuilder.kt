/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs.impl

import net.codesup.hardgraph.core.codecs.DecodedValue
import net.codesup.hardgraph.core.codecs.BuilderInput
import net.codesup.hardgraph.core.codecs.BuilderValue
import net.codesup.hardgraph.core.codecs.ObjectBuilder
import java.lang.reflect.Array
import kotlin.reflect.KClass
import kotlin.reflect.full.cast
import kotlin.reflect.full.primaryConstructor

/**
 * Accumulates decoded elements and builds the array or sequence requested by the layout.
 *
 * @param kClass Collection or array class to instantiate from decoded elements.
 */
class InlineSequenceObjectBuilder<T : Any>(private val kClass: KClass<T>) : ObjectBuilder<T> {
    private val elements = DecodedSequenceElements()

    override fun beginObject(input: BuilderInput) {
        elements.elementClass = input.payloadArguments.single().codec.valueClass
    }

    override fun accept(value: BuilderValue<T>) {
        require(value is BuilderValue.Embedded) { "Sequence builders require elements" }
        elements.add((value.content as DecodedValue<*>).value)
    }

    override fun build(): T {
        standardSequenceFactories[kClass]?.let { return kClass.cast(it(elements)) }
        return when {
            kClass.java.isArray -> {
                val array = Array.newInstance(kClass.java.componentType, elements.size)
                elements.forEachIndexed { index, value -> Array.set(array, index, value) }
                kClass.cast(array)
            }
            else -> requireNotNull(kClass.primaryConstructor) {
                "Sequence type ${kClass.qualifiedName} requires a primary constructor"
            }.call(elements)
        }
    }
}
