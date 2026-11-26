/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.codecs.impl.InlineSequenceObjectBuilderStrategy
import net.codesup.hardgraph.objectio.codecs.impl.ValueConstructorObjectBuilderFactory
import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.TypeRefTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Checks the value events visible to a decorator of the standard object builders. */
class BuilderValueTest {
    data class Box<T>(val item: T)
    data class Sample(val box: Box<String>, val sequence: ArrayList<String?>, val map: LinkedHashMap<String?, String?>)

    private fun <P : Any> recording(
        factory: ObjectBuilderFactory<P>, events: MutableList<BuilderValue<P>>,
    ): ObjectBuilderFactory<P> = object : ObjectBuilderFactory<P> by factory {
        override fun objectBuilder(classLayout: ClassLayout<P>): ObjectBuilder<P> {
            val delegate = factory.objectBuilder(classLayout)
            return object : ObjectBuilder<P> by delegate {
                override fun accept(value: BuilderValue<P>) {
                    events.add(value)
                    delegate.accept(value)
                }
            }
        }
    }

    @Test
    fun preservesPropertyBindingsAndGroupsEmbeddedSlotsInWireOrder() {
        val properties = mutableListOf<BuilderValue<Box<*>>>()
        val elements = mutableListOf<BuilderValue<ArrayList<*>>>()
        val entries = mutableListOf<BuilderValue<LinkedHashMap<*, *>>>()
        testClasses {
            referenceClass<Sample>()
            valueClass(Box::class) {
                setObjectBuilderFactory(recording(ValueConstructorObjectBuilderFactory(Box::class), properties))
            }
            valueClass(ArrayList::class) {
                setObjectBuilderFactory(recording(InlineSequenceObjectBuilderStrategy.factory(ArrayList::class), elements))
            }
            valueClass(LinkedHashMap::class) {
                setObjectBuilderFactory(recording(InlineSequenceObjectBuilderStrategy.factory(LinkedHashMap::class), entries))
            }
        }.use { (session) ->
            val sample = Sample(Box("property"), arrayListOf("first", null), linkedMapOf(null to "value", "key" to null))
            assertEquals(sample, session.get(session.put(sample), Sample::class))
        }

        val property = assertIs<BuilderValue.Property<*, *>>(properties.single())
        assertEquals(Box<*>::item, property.layout.prop)
        assertEquals(TypeRefTarget.Parameter(0), property.layout.type.target)
        assertEquals(String::class, property.decoded.argument.codec.valueClass)
        assertEquals("property", property.decoded.value)

        fun value(node: DecodedContent): Any? {
            val slot = assertIs<DecodedValue<*>>(node)
            assertEquals(String::class, slot.argument.codec.valueClass)
            assertTrue(slot.argument.type.isNullable)
            return slot.value
        }
        assertEquals(listOf("first", null), elements.map { value(assertIs<BuilderValue.Embedded<*>>(it).content) })
        assertEquals(listOf(listOf(null, "value"), listOf("key", null)), entries.map {
            val group = assertIs<DecodedContent.Group>(assertIs<BuilderValue.Embedded<*>>(it).content)
            group.members.map(::value)
        })
    }
}
