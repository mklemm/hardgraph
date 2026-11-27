/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.store.getVersionId
import net.codesup.hardgraph.objectio.buffer.ByteBufferDataSource
import net.codesup.hardgraph.objectio.meta.TypeKind
import net.codesup.hardgraph.objectio.meta.TypeRef
import net.codesup.hardgraph.objectio.codecs.impl.DefaultClassValueCodecFactory
import net.codesup.hardgraph.objectio.meta.persistent.PayloadEncoding
import net.codesup.hardgraph.objectio.codecs.impl.InlineSequenceObjectBuilderStrategy
import net.codesup.hardgraph.objectio.codecs.impl.PrimitiveCodecs
import net.codesup.hardgraph.objectio.store.StoredType
import net.codesup.hardgraph.objectio.meta.persistent.StoredTypeRef
import java.nio.ByteBuffer
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame

/**
 * Checks how element type, nullability, and reference overrides affect stored and inline
 * sequence payloads.
 */
class InlineSequenceTest {
    @Test
    fun iterableCanUseItsConstructorPropertiesWhenTheCodecSelectsOrderedProperties() {
        testClasses {
            referenceClass<Scalars>()
            valueClass(Values::class) {
                setCodecFactory(DefaultClassValueCodecFactory(PayloadEncoding.OrderedProperties))
            }
        }.use { (session, registry) ->
            val layout = registry.layoutFor(Values::class)
            assertEquals(PayloadEncoding.OrderedProperties, layout.payloadEncoding)
            assertEquals(listOf("elements"), layout.propertyLayouts.map { it.prop.name })
            val value = Scalars(Values(listOf(1, 2)), null)
            assertEquals(value.numbers.elements, session.get(session.put(value), Scalars::class).numbers.elements)
        }
    }

    @Test
    fun bindsElementTypesAndNullabilityPerProperty() {
        val fixture = testClasses {
            referenceClass(Scalars::class) {}
            valueClass(Values::class) {
                setObjectBuilderFactory(InlineSequenceObjectBuilderStrategy.factory(Values::class))
            }
        }
        val (session, _, _, context) = fixture
        val store = session.storeSession

        val id = context.store(Scalars(Values(listOf(1, 2)), Values(listOf("é", null))))
        val restored = context.load(id, Scalars::class)
        assertEquals(listOf(1, 2), restored.numbers.elements)
        assertEquals(listOf("é", null), restored.text?.elements)
        assertEquals(1, fixture.recordCount)

        val buffer = ByteBuffer.wrap(store.load(id).bytes)
        val source = ByteBufferDataSource(buffer)
        assertEquals(2, source.getInt())
        assertEquals(1, source.getInt())
        assertEquals(2, source.getInt())
        assertEquals(true, source.getBoolean())
        assertEquals(2, source.getInt())
        assertEquals("é", source.getNullableString())
        assertNull(source.getNullableString())
        assertEquals(0, buffer.remaining())

        val empty = context.load(context.store(Scalars(Values(emptyList()), null)), Scalars::class)
        assertEquals(emptyList(), empty.numbers.elements)
        assertNull(empty.text)
    }

    @Test
    fun roundTripsReferencesAndPolymorphicInlineElements() {
        val fixture = testClasses {
            referenceClass(Objects::class) {}
            referenceClass(Entity::class) {}
            valueClass(Value::class) {}
            valueClass(DerivedValue::class) {}
            valueClass(Values::class) {
                setObjectBuilderFactory(InlineSequenceObjectBuilderStrategy.factory(Values::class))
            }
        }
        val (_, _, _, context) = fixture

        val entity = Entity(27)
        val id = context.store(Objects(Values(listOf(entity, null, entity)), Values(listOf(DerivedValue(4), null))))
        val restored = context.load(id, Objects::class)
        val (first, second, third) = restored.references.elements
        assertEquals(27, first?.number)
        assertNull(second)
        assertSame(first, third)
        assertEquals(4, assertIs<DerivedValue>(restored.values.elements[0]).number)
        assertNull(restored.values.elements[1])
        assertEquals(2, fixture.recordCount)
    }

    @Test
    fun roundTripsObjectArraysAndArrayLists() {
        val fixture = testClasses { referenceClass(BuiltInSequences::class) {} }
        val (session, registry, _, context) = fixture
        val store = session.storeSession

        val input = BuiltInSequences(arrayOf("é", null), arrayListOf(7, null, 42), arrayOf(5))
        val id = context.store(input)
        val restored = context.load(id, BuiltInSequences::class)
        assertContentEquals(input.array, restored.array)
        assertEquals(input.array.javaClass, restored.array.javaClass)
        assertEquals(input.list, restored.list)
        assertEquals<Class<*>>(ArrayList::class.java, restored.list.javaClass)
        assertContentEquals(input.optional, restored.optional)
        assertEquals(input.optional?.javaClass, restored.optional?.javaClass)
        assertEquals(1, fixture.recordCount)

        val empty = context.load(
            context.store(BuiltInSequences(emptyArray(), arrayListOf(), null)),
            BuiltInSequences::class,
        )
        assertContentEquals(emptyArray<String?>(), empty.array)
        assertEquals(emptyList(), empty.list)
        assertNull(empty.optional)

        val record = store.load(id)
        val payload = ByteBuffer.wrap(record.bytes)
        val source = ByteBufferDataSource(payload)
        assertEquals(2, source.getInt())
        assertEquals("é", source.getNullableString())
        assertNull(source.getNullableString())
        assertEquals(registry.layoutFor(ArrayList::class).id, source.getVersionId())
        payload.putInt(-1)
        (store as MemoryStore.MemorySession).corruptRecord(id, record.type, record.bytes)
        assertFailsWith<IllegalArgumentException> { context.forPartition(context.partition).load(id, BuiltInSequences::class) }
    }

    @Test
    fun derivesASequenceSubtypeWithEachPropertyElementSchema() {
        val fixture = testClasses {
            referenceClass(PolymorphicSequences::class) {}
            valueClass(OpenValues::class) {
                setObjectBuilderFactory(InlineSequenceObjectBuilderStrategy.factory(OpenValues::class))
            }
            valueClass(DerivedValues::class) {
                setObjectBuilderFactory(InlineSequenceObjectBuilderStrategy.factory(DerivedValues::class))
            }
        }
        val (_, _, _, context) = fixture

        val id = context.store(PolymorphicSequences(DerivedValues(listOf(9)), DerivedValues(listOf("é", null))))
        val restored = context.load(id, PolymorphicSequences::class)
        assertIs<DerivedValues<*>>(restored.numbers)
        assertIs<DerivedValues<*>>(restored.text)
        assertEquals(listOf(9), restored.numbers.elements)
        assertEquals(listOf("é", null), restored.text.elements)
    }

    @Test
    fun storedSequencesPreserveElementMetadataAndCanBeLoadedDirectly() {
        val fixture = testClasses {
            referenceClass(StoredSequences::class) {}
            referenceClass(ArrayList::class) {}
        }
        val (session, registry, _, writer) = fixture
        val store = session.storeSession
        val list = arrayListOf("é", null)
        val holderId = writer.store(StoredSequences(list, list))
        val listId = registry.layoutFor(ArrayList::class).identityManager.obtainId(list)
        val record = store.load(listId)

        assertEquals(StoredType(
            registry.layoutFor(ArrayList::class).id,
            StoredTypeRef(checkNotNull(PrimitiveCodecs.idFor(String::class)), true, TypeKind.Primitive),
        ), record.type)
        assertEquals(2, fixture.recordCount)
        assertEquals(2 * 32, store.load(holderId).bytes.size)

        val restored = writer.load(holderId, StoredSequences::class)
        assertEquals(list, restored.first)
        assertSame(restored.first, restored.second)
        assertEquals<List<Any?>>(list, writer.load(listId, ArrayList::class))

        (store as MemoryStore.MemorySession).corruptRecord(listId, record.type.copy(arguments = listOf(assertIs<StoredTypeRef>(record.type.arguments.single()).copy(isNullable = false))), record.bytes)
        assertFailsWith<IllegalArgumentException> { writer.forPartition(writer.partition).load(holderId, StoredSequences::class) }
        (store as MemoryStore.MemorySession).corruptRecord(listId, StoredType(record.type.typeId), record.bytes)
        assertFailsWith<IllegalArgumentException> { writer.forPartition(writer.partition).load(listId, ArrayList::class) }
    }

    @Test
    fun storedElementKindOverridesTheDeclaredClassKind() {
        val fixture = testClasses {
            referenceClass(Entity::class) {}
            referenceClass(ArrayList::class) {}
        }
        val (session, registry, _, writer) = fixture
        val store = session.storeSession
        val container = registry.layoutFor(ArrayList::class)
        val entityLayout = registry.layoutFor(Entity::class)
        val referenceType = TypeRef<Entity>(entityLayout.id, true, TypeKind.ReferenceType)
        val valueType = referenceType.copy(typeKind = TypeKind.ValueType)
        val referenceSequence = TypeRef<ArrayList<*>>(container.id, false, container.kind, listOf(referenceType))
        val valueSequence = referenceSequence.copy(arguments = listOf(valueType))

        val entity = Entity(27)
        val inlineId = writer.store(arrayListOf(entity, null), valueSequence)
        assertEquals(1, fixture.recordCount)
        val referenceId = writer.store(arrayListOf(entity, null), referenceSequence)
        assertEquals(3, fixture.recordCount)
        assertEquals(TypeKind.ReferenceType, entityLayout.kind)
        assertEquals(StoredTypeRef(entityLayout.id, true, TypeKind.ValueType), store.load(inlineId).type.elementType)
        assertEquals(StoredTypeRef(entityLayout.id, true, TypeKind.ReferenceType), store.load(referenceId).type.elementType)

        assertEquals(listOf(27, null), writer.load(inlineId, ArrayList::class).map { (it as Entity?)?.number })
        assertEquals(listOf(27, null), writer.load(referenceId, ArrayList::class).map { (it as Entity?)?.number })
        assertFailsWith<IllegalArgumentException> { writer.load(inlineId, referenceSequence) }
        assertFailsWith<IllegalArgumentException> { writer.load(referenceId, valueSequence) }
    }

    @Test
    fun overridesTheElementKindForOnePropertyOnly() {
        val fixture = testClasses {
            referenceClass(ArrayList::class) {}
            referenceClass(Entity::class) {}
            referenceClass(MixedElementKinds::class) {
                property(MixedElementKinds::inlineValues) {
                    kind(TypeKind.ValueType, 0)
                }
            }
        }
        val (session, registry, _, writer) = fixture
        val store = session.storeSession
        val entity = Entity(42)
        val input = MixedElementKinds(arrayListOf(entity, null), arrayListOf(entity, null))
        val id = writer.store(input)

        val entityType = registry.layoutFor(Entity::class).id
        val containerType = registry.layoutFor(ArrayList::class).id
        val inlineRecord = store.load(registry.layoutFor(ArrayList::class).identityManager.obtainId(input.inlineValues))
        val referenceRecord = store.load(registry.layoutFor(ArrayList::class).identityManager.obtainId(input.references))
        assertEquals(StoredType(containerType, StoredTypeRef(entityType, true, TypeKind.ValueType)), inlineRecord.type)
        assertEquals(StoredType(containerType, StoredTypeRef(entityType, true, TypeKind.ReferenceType)), referenceRecord.type)
        assertEquals(Int.SIZE_BYTES * 2 + Byte.SIZE_BYTES * 2, inlineRecord.bytes.size)
        assertEquals(Int.SIZE_BYTES + 32 + Byte.SIZE_BYTES * 2, referenceRecord.bytes.size)
        assertEquals(4, fixture.recordCount)

        val restored = writer.load(id, MixedElementKinds::class)
        assertEquals(listOf(42, null), restored.inlineValues.map { it?.number })
        assertEquals(listOf(42, null), restored.references.map { it?.number })
        assertNotSame(restored.references.first(), restored.inlineValues.first())
    }

    @Test
    fun overridesThePropertyKindIndependentlyOfItsElementKind() {
        val fixture = testClasses {
            valueClass(Entity::class) {}
            valueClass(ArrayList::class) {}
            referenceClass(MixedPropertyKinds::class) {
                property(MixedPropertyKinds::storedList) {
                    typeKind = TypeKind.ReferenceType
                }
            }
        }
        val (session, registry, _, writer) = fixture
        val store = session.storeSession
        val entity = Entity(42)
        val input = MixedPropertyKinds(arrayListOf(entity), arrayListOf(entity))
        val id = writer.store(input)

        assertEquals(2, fixture.recordCount)
        val storedListId = registry.layoutFor(ArrayList::class).identityManager.obtainId(input.storedList)
        val record = store.load(storedListId)
        assertEquals(StoredTypeRef(registry.layoutFor(Entity::class).id, false, TypeKind.ValueType), record.type.elementType)

        val payload = ByteBufferDataSource(ByteBuffer.wrap(store.load(id).bytes))
        assertEquals(registry.layoutFor(ArrayList::class).id, payload.getVersionId())
        assertEquals(1, payload.getInt())
        assertEquals(42, payload.getInt())
        assertEquals(storedListId, payload.getVersionId())

        val restored = writer.load(id, MixedPropertyKinds::class)
        assertEquals(42, restored.inlineList.single().number)
        assertEquals(42, restored.storedList.single().number)
    }

    class MixedPropertyKinds(val inlineList: ArrayList<Entity>, val storedList: ArrayList<Entity>)
    class MixedElementKinds(val inlineValues: ArrayList<Entity?>, val references: ArrayList<Entity?>)
    class StoredSequences(val first: ArrayList<String?>, val second: ArrayList<String?>)

    class PolymorphicSequences(val numbers: OpenValues<Int>, val text: OpenValues<String?>)
    open class OpenValues<E>(val elements: List<E>) : Iterable<E> by elements
    class DerivedValues<E>(elements: List<E>) : OpenValues<E>(elements)

    class BuiltInSequences(val array: Array<String?>, val list: ArrayList<Int?>, val optional: Array<Int>?)

    class Values<E>(val elements: List<E>) : Iterable<E> {
        val size: Int get() = elements.size
        override fun iterator(): Iterator<E> = elements.iterator()
    }

    class Scalars(val numbers: Values<Int>, val text: Values<String?>?)
    class Objects(val references: Values<Entity?>, val values: Values<Value?>)
    class Entity(val number: Int)
    open class Value
    class DerivedValue(val number: Int) : Value()
}
