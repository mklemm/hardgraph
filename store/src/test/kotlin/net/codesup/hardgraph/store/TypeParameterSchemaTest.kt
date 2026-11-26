/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.store

import net.codesup.hardgraph.objectio.codecs.impl.PrimitiveCodecs
import net.codesup.hardgraph.objectio.meta.*
import net.codesup.hardgraph.objectio.store.*
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.reflect.KVariance
import kotlin.test.*

/**
 * Checks that type parameters, bounds, projections, and collection classifiers survive
 * publication and reopening.
 */
class TypeParameterSchemaTest {
    @TempDir lateinit var directory: Path

    interface Rule<X>
    open class Leaf(val value: Int)
    class DerivedLeaf(value: Int) : Leaf(value)
    data class Holder(val leaf: Leaf)
    class Signature<in I, out O : Leaf, T, S : T> where T : Comparable<T>, T : Rule<Map<in String, List<Leaf?>?>>, T : Iterable<*>

    @Test
    fun publishesNestedRecursiveAndProjectedBoundsWithoutDiscoveringSubtypes() {
        val path = directory.resolve("parameters.mv")
        MVStoreByteStore(path).use { bytes ->
            bytes.objectStore { referenceClass(Signature::class) }.publishSchema()
        }
        MVStoreByteStore(path).use { bytes ->
            val schema = bytes.readSchema()
            fun layout(type: kotlin.reflect.KClass<*>) = requireNotNull(schema.latest(type.java.name))
            val parameters = layout(Signature::class).layout.typeParameters
            assertEquals(listOf("I", "O", "T", "S"), parameters.map { it.name })
            assertEquals(listOf(KVariance.IN, KVariance.OUT, KVariance.INVARIANT, KVariance.INVARIANT), parameters.map { it.variance })
            assertEquals(listOf(0, 1, 2, 3), parameters.map { it.index })
            val any = parameters[0].upperBounds.single()
            assertEquals(TypeRefTarget.Layout(layout(Any::class).id), any.target)
            assertTrue(any.isNullable)
            val leaf = TypeRefTarget.Layout(layout(Leaf::class).id)
            assertEquals(leaf, parameters[1].upperBounds.single().target)
            val bounds = parameters[2].upperBounds.associateBy { it.target }
            val recursive = bounds.getValue(TypeRefTarget.Layout(layout(Comparable::class).id)).arguments.single()
            assertSame(parameters[2], assertIs<TypeRefTarget.Parameter>(recursive.target).resolve(parameters))
            val sibling = parameters[3].upperBounds.single()
            assertEquals(recursive.target, sibling.target)
            val star = bounds.getValue(TypeRefTarget.Layout(layout(Iterable::class).id)).arguments.single()
            assertEquals(TypeRefTarget.Star, star.target)
            val map = bounds.getValue(TypeRefTarget.Layout(layout(Rule::class).id)).arguments.single()
            assertEquals(TypeRefTarget.Layout(layout(Map::class).id), map.target)
            assertEquals("kotlin.collections.Map", map.kotlinCollectionClassifier)
            val (key, list) = map.arguments
            assertEquals("kotlin.collections.List", list.kotlinCollectionClassifier)
            assertEquals(TypeRefTarget.Layout(requireNotNull(PrimitiveCodecs.idFor(String::class))), key.target)
            assertEquals(KVariance.IN, key.variance)
            assertEquals(TypeRefTarget.Layout(layout(List::class).id), list.target)
            assertTrue(list.isNullable)
            assertEquals(leaf, list.arguments.single().target)
            assertTrue(list.arguments.single().isNullable)
            assertNull(schema.latest(DerivedLeaf::class.java.name))

            bytes.objectStore(schema) { referenceClass<Holder>() }.session().use { session ->
                assertFailsWith<IllegalArgumentException> { session.put(Holder(DerivedLeaf(1))) }
            }
            bytes.objectStore(schema) {
                referenceClass<Holder>()
                referenceClass<DerivedLeaf>()
            }.session().use { session -> session.put(Holder(DerivedLeaf(1))); session.commit() }
        }
    }

    data class Lower(val number: Int)
    data class Projected(val nested: Box<out Pair<Box<in Lower?>?, Box<*>>>?)

    @Test
    fun nestedPropertyProjectionsSurviveReopeningTheStore() {
        val path = directory.resolve("property-projections.mv")
        MVStoreByteStore(path).use { bytes ->
            bytes.objectStore { referenceClass<Projected>() }.publishSchema()
        }
        MVStoreByteStore(path).use { bytes ->
            val schema = bytes.readSchema()
            val layout = requireNotNull(schema.latest(Projected::class.java.name))
            val field = layout.layout.propertyLayouts.single()
            val box = TypeRefTarget.History(requireNotNull(schema.latest(Box::class.java.name)).id.objectId)
            val lower = TypeRefTarget.History(requireNotNull(schema.latest(Lower::class.java.name)).id.objectId)
            val pair = TypeRefTarget.History(requireNotNull(schema.latest(Pair::class.java.name)).id.objectId)
            val expected = TypeBound(box, true, KVariance.INVARIANT, listOf(
                TypeBound(pair, false, KVariance.OUT, listOf(
                    TypeBound(box, true, KVariance.INVARIANT, listOf(TypeBound(lower, true, KVariance.IN, emptyList()))),
                    TypeBound(box, false, KVariance.INVARIANT, listOf(TypeBound(TypeRefTarget.Star, true, null, emptyList()))),
                )),
            ))
            assertEquals(expected, field.declaredType)
            val wire = field.type.arguments.single()
            assertEquals(pair, wire.target)
            assertEquals(TypeRefTarget.Star, wire.arguments.first().arguments.single().target)

            val reader = bytes.objectStore(schema)
            val bound = reader.classRegistry.layoutFor(TypeRef<Projected>(layout.id, false, TypeKind.ReferenceType))
            assertEquals(expected, bound.propertyLayouts.single().declaredType)
        }
    }

    data class Sink<T>(val label: String)
    data class Consumer(val sink: Sink<in Lower>)

    @Test
    fun aCustomCodecCanWriteAContravariantPropertyWithoutAnElementCodec() {
        val path = directory.resolve("contravariant-codec.mv")
        fun ClassRegistryBuilder.configureSink() = simpleValueClasses {
            codec<Sink<*>>({ putString(it.label) }, { Sink<Any>(getString()) }, "test.sink")
        }
        val input = Consumer(Sink<Any>("all values"))
        val id = MVStoreByteStore(path).use { bytes ->
            bytes.objectStore { configureSink(); referenceClass<Consumer>() }.session().use { session ->
                session.put(input).also { session.commit() }
            }
        }
        MVStoreByteStore(path).use { bytes ->
            bytes.objectStore(bytes.readSchema()) { configureSink() }.session().use { session ->
                assertEquals(input, session.get(id, Consumer::class))
            }
        }
    }

    interface Entries<T> : Iterable<MutableMap.MutableEntry<T, MutableSet<T>?>>

    @Test
    fun retainsCollectionClassifiersInsideGenericSupertypeArguments() {
        val path = directory.resolve("collection-supertype.mv")
        MVStoreByteStore(path).use { bytes -> bytes.objectStore { referenceClass(Entries::class) }.publishSchema() }
        val schema = MVStoreByteStore(path).use { it.readSchema() }
        val entries = requireNotNull(schema.latest(Entries::class.java.name))
        val iterable = schema.interfacesOf(entries).single()
        assertEquals("kotlin.collections.Iterable", iterable.kotlinCollectionClassifier)
        val entry = iterable.arguments.single()
        assertEquals("kotlin.collections.MutableMap.MutableEntry", entry.kotlinCollectionClassifier)
        assertEquals("kotlin.collections.MutableSet", entry.arguments[1].kotlinCollectionClassifier)
        assertTrue(entry.arguments[1].isNullable)
    }

    data class FormerRows(val items: List<MutableList<String>>)
    data class Rows(val items: List<List<String>>)

    @Test
    fun changingOnlyTheNestedCollectionClassifierCreatesALayoutRevision() {
        val path = directory.resolve("collection-classifier-history.mv")
        val first = MVStoreByteStore(path).use { bytes ->
            bytes.objectStore { valueClass(List::class) }.publishSchema()
            val writer = bytes.objectStore { referenceClass<FormerRows>() }
            val original = requireNotNull(writer.classRegistry.layoutFor(FormerRows::class).updatedVersion)
            // Give the reflected old declaration the binary name it would have had in the previous build.
            val old = original.copy(layout = original.layout.copy(className = Rows::class.java.name))
            writer.session(StorePartition.Meta).use { meta -> meta.put(old); meta.commit() }
            old.id
        }
        MVStoreByteStore(path).use { bytes ->
            bytes.objectStore { referenceClass<Rows>() }.publishSchema()
        }
        MVStoreByteStore(path).use { bytes ->
            val schema = bytes.readSchema()
            val history = schema.history(first.objectId)
            assertEquals(2, history.size)
            assertEquals(first, history.first().id)
            assertEquals(first, history.last().previousVersion?.id)
            val (old, current) = history.map { it.layout.propertyLayouts.single() }
            assertEquals(old.type, current.type)
            assertEquals("kotlin.collections.List", old.declaredType.kotlinCollectionClassifier)
            val inner = old.declaredType.arguments.single()
            assertEquals("kotlin.collections.MutableList", inner.kotlinCollectionClassifier)
            assertNull(inner.arguments.single().kotlinCollectionClassifier)
            assertEquals(old.copy(declaredType = old.declaredType.copy(
                arguments = listOf(inner.copy(kotlinCollectionClassifier = "kotlin.collections.List"))
            )), current)
            bytes.objectStore { referenceClass<Rows>() }.publishSchema()
            assertEquals(history, bytes.readSchema().history(first.objectId))
        }
    }

    data class Box<A>(val item: A)

    @Test
    fun aChangedDeclarationVersionsTheLayoutAndKeepsHistoricalParameterNames() {
        MVStoreByteStore(directory.resolve("parameter-history.mv")).use { bytes ->
            val writer = bytes.objectStore { referenceClass(Box::class) }
            val current = requireNotNull(writer.classRegistry.layoutFor(Box::class).updatedVersion)
            val declared = current.layout.typeParameters.single()
            val old = current.copy(layout = current.layout.copy(typeParameters = listOf(declared.copy(name = "Historical"))))
            writer.session(StorePartition.Meta).use { meta ->
                meta.put(requireNotNull(writer.classRegistry.layoutFor(Any::class).updatedVersion))
                meta.put(old)
                meta.commit()
            }
            bytes.objectStore(bytes.readSchema()) { referenceClass(Box::class) }.publishSchema()
            val schema = bytes.readSchema()
            val head = requireNotNull(schema.latest(Box::class.java.name))
            assertEquals(old.id, head.previousVersion?.id)
            assertEquals(old.layout.copy(typeParameters = listOf(declared)), head.layout)
            val runtime = bytes.objectStore(schema) { referenceClass(Box::class) }.classRegistry
            val historical = runtime.layoutFor(TypeRef<Any>(old.id, false, TypeKind.ReferenceType))
            val slot = assertIs<TypeRefTarget.Parameter>(historical.propertyLayouts.single().type.target)
            assertEquals("Historical", slot.resolve(historical.typeParameters)?.name)
            assertEquals("A", slot.resolve(runtime.layoutFor(Box::class).typeParameters)?.name)
        }
    }
}
