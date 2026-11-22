package net.codesup.hardgraph.objectio.serializers

import net.codesup.hardgraph.objectio.buffer.ByteBufferDataSource
import net.codesup.hardgraph.objectio.meta.ClassRegistryBuilder
import net.codesup.hardgraph.objectio.meta.TypeKind
import net.codesup.hardgraph.objectio.meta.TypeRef
import net.codesup.hardgraph.objectio.serializers.def.InlineSequenceObjectBuilderStrategy
import net.codesup.hardgraph.objectio.serializers.def.PrimitiveCodecs
import net.codesup.hardgraph.objectio.store.ObjectStore
import net.codesup.hardgraph.objectio.store.StoredObject
import net.codesup.hardgraph.objectio.store.StoredType
import net.codesup.hardgraph.objectio.store.StoredTypeRef
import java.nio.ByteBuffer
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame

class InlineSequenceTest {
    @Test
    fun bindsElementTypesAndNullabilityPerProperty() {
        val registry = ClassRegistryBuilder().apply {
            referenceClass(Scalars::class) {}
            valueClass(Values::class) {
                sequence(true)
                setObjectBuilderFactory(InlineSequenceObjectBuilderStrategy.factory(Values::class))
            }
        }.build()
        val store = MemoryStore()
        val builder = SerializerContextBuilder(registry)
        builder.getOrCreateSerializer(registry.layoutFor(Scalars::class))
        val context = builder.build(store)

        val id = context.store(Scalars(Values(listOf(1, 2)), Values(listOf("é", null))))
        val restored = context.load(id, Scalars::class)
        assertEquals(listOf(1, 2), restored.numbers.elements)
        assertEquals(listOf("é", null), restored.text?.elements)
        assertEquals(1, store.size)

        val buffer = ByteBuffer.wrap(store.get(id).bytes)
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
        val registry = ClassRegistryBuilder().apply {
            referenceClass(Objects::class) {}
            referenceClass(Entity::class) {}
            valueClass(Value::class) {}
            valueClass(DerivedValue::class) {}
            valueClass(Values::class) {
                sequence(true)
                setObjectBuilderFactory(InlineSequenceObjectBuilderStrategy.factory(Values::class))
            }
        }.build()
        val store = MemoryStore()
        val builder = SerializerContextBuilder(registry)
        builder.getOrCreateSerializer(registry.layoutFor(Objects::class))
        builder.getOrCreateSerializer(registry.layoutFor(DerivedValue::class))
        val context = builder.build(store)

        val entity = Entity(27)
        val id = context.store(Objects(Values(listOf(entity, null, entity)), Values(listOf(DerivedValue(4), null))))
        val restored = context.load(id, Objects::class)
        val (first, second, third) = restored.references.elements
        assertEquals(27, first?.number)
        assertNull(second)
        assertSame(first, third)
        assertEquals(4, assertIs<DerivedValue>(restored.values.elements[0]).number)
        assertNull(restored.values.elements[1])
        assertEquals(2, store.size)
    }

    @Test
    fun roundTripsObjectArraysAndArrayLists() {
        val registry = ClassRegistryBuilder().apply { referenceClass(BuiltInSequences::class) {} }.build()
        val store = MemoryStore()
        val builder = SerializerContextBuilder(registry)
        builder.getOrCreateSerializer(registry.layoutFor(BuiltInSequences::class))
        val context = builder.build(store)

        val input = BuiltInSequences(arrayOf("é", null), arrayListOf(7, null, 42), arrayOf(5))
        val id = context.store(input)
        val restored = context.load(id, BuiltInSequences::class)
        assertContentEquals(input.array, restored.array)
        assertEquals(input.array.javaClass, restored.array.javaClass)
        assertEquals(input.list, restored.list)
        assertEquals<Class<*>>(ArrayList::class.java, restored.list.javaClass)
        assertContentEquals(input.optional, restored.optional)
        assertEquals(input.optional?.javaClass, restored.optional?.javaClass)
        assertEquals(1, store.size)

        val empty = context.load(
            context.store(BuiltInSequences(emptyArray(), arrayListOf(), null)),
            BuiltInSequences::class,
        )
        assertContentEquals(emptyArray<String?>(), empty.array)
        assertEquals(emptyList(), empty.list)
        assertNull(empty.optional)

        val record = store.get(id)
        val payload = ByteBuffer.wrap(record.bytes)
        val source = ByteBufferDataSource(payload)
        assertEquals(2, source.getInt())
        assertEquals("é", source.getNullableString())
        assertNull(source.getNullableString())
        assertEquals(registry.layoutFor(ArrayList::class).id, source.getUuid())
        payload.putInt(-1)
        assertFailsWith<IllegalArgumentException> { context.load(id, BuiltInSequences::class) }
    }

    @Test
    fun derivesASequenceSubtypeWithEachPropertyElementSchema() {
        val registry = ClassRegistryBuilder().apply {
            referenceClass(PolymorphicSequences::class) {}
            valueClass(OpenValues::class) {
                setObjectBuilderFactory(InlineSequenceObjectBuilderStrategy.factory(OpenValues::class))
            }
            valueClass(DerivedValues::class) {
                setObjectBuilderFactory(InlineSequenceObjectBuilderStrategy.factory(DerivedValues::class))
            }
        }.build()
        val builder = SerializerContextBuilder(registry)
        builder.getOrCreateSerializer(registry.layoutFor(PolymorphicSequences::class))
        val context = builder.build(MemoryStore())

        val id = context.store(PolymorphicSequences(DerivedValues(listOf(9)), DerivedValues(listOf("é", null))))
        val restored = context.load(id, PolymorphicSequences::class)
        assertIs<DerivedValues<*>>(restored.numbers)
        assertIs<DerivedValues<*>>(restored.text)
        assertEquals(listOf(9), restored.numbers.elements)
        assertEquals(listOf("é", null), restored.text.elements)
    }

    @Test
    fun storedSequencesPreserveElementMetadataAndCanBeLoadedDirectly() {
        val registry = ClassRegistryBuilder().apply {
            referenceClass(StoredSequences::class) {}
            referenceClass(ArrayList::class) {}
        }.build()
        val store = MemoryStore()
        val builder = SerializerContextBuilder(registry)
        builder.getOrCreateSerializer(registry.layoutFor(StoredSequences::class))
        val writer = builder.build(store)
        val list = arrayListOf("é", null)
        val holderId = writer.store(StoredSequences(list, list))
        val listId = registry.identityStrategy.getId(list)
        val record = store.get(listId)

        assertEquals(StoredType(
            registry.layoutFor(ArrayList::class).id,
            StoredTypeRef(checkNotNull(PrimitiveCodecs.idFor(String::class)), true, TypeKind.Primitive),
        ), record.type)
        assertEquals(2, store.size)
        assertEquals(4 * Long.SIZE_BYTES, store.get(holderId).bytes.size)

        val reader = SerializerContextBuilder(registry).build(store)
        val restored = reader.load(holderId, StoredSequences::class)
        assertEquals(list, restored.first)
        assertSame(restored.first, restored.second)
        assertEquals<List<Any?>>(list, reader.load(listId, ArrayList::class))

        store.store(listId, record.type.copy(elementType = checkNotNull(record.type.elementType).copy(isNullable = false)), record.bytes)
        assertFailsWith<IllegalArgumentException> { reader.load(holderId, StoredSequences::class) }
        store.store(listId, StoredType(record.type.typeId), record.bytes)
        assertFailsWith<IllegalArgumentException> { reader.load(listId, ArrayList::class) }
    }

    @Test
    fun storedElementKindOverridesTheDeclaredClassKind() {
        val registry = ClassRegistryBuilder().apply {
            referenceClass(Entity::class) {}
            referenceClass(ArrayList::class) {}
        }.build()
        val store = MemoryStore()
        val builder = SerializerContextBuilder(registry)
        val container = registry.layoutFor(ArrayList::class)
        val entityLayout = registry.layoutFor(Entity::class)
        val referenceType = TypeRef<Entity>(entityLayout.id, true, TypeKind.ReferenceType)
        val valueType = referenceType.copy(typeKind = TypeKind.ValueType)
        val referenceSequence = builder.createSequenceSerializer(container, referenceType)
        val valueSequence = builder.createSequenceSerializer(container, valueType)
        val writer = builder.build(store)

        val entity = Entity(27)
        val inlineId = writer.store(arrayListOf(entity, null), valueSequence)
        assertEquals(1, store.size)
        val referenceId = writer.store(arrayListOf(entity, null), referenceSequence)
        assertEquals(3, store.size)
        assertEquals(TypeKind.ReferenceType, entityLayout.kind)
        assertEquals(StoredTypeRef(entityLayout.id, true, TypeKind.ValueType), store.get(inlineId).type.elementType)
        assertEquals(StoredTypeRef(entityLayout.id, true, TypeKind.ReferenceType), store.get(referenceId).type.elementType)

        val reader = SerializerContextBuilder(registry).build(store)
        assertEquals(listOf(27, null), reader.load(inlineId, ArrayList::class).map { (it as Entity?)?.number })
        assertEquals(listOf(27, null), reader.load(referenceId, ArrayList::class).map { (it as Entity?)?.number })
        assertFailsWith<IllegalArgumentException> { reader.load(inlineId, referenceSequence) }
        assertFailsWith<IllegalArgumentException> { reader.load(referenceId, valueSequence) }
    }

    @Test
    fun overridesTheElementKindForOnePropertyOnly() {
        val registry = ClassRegistryBuilder().apply {
            referenceClass(ArrayList::class) {}
            referenceClass(Entity::class) {}
            referenceClass(MixedElementKinds::class) {
                property(MixedElementKinds::inlineValues) {
                    elementTypeKind = TypeKind.ValueType
                }
            }
        }.build()
        val store = MemoryStore()
        val builder = SerializerContextBuilder(registry)
        builder.getOrCreateSerializer(registry.layoutFor(MixedElementKinds::class))
        val writer = builder.build(store)
        val entity = Entity(42)
        val input = MixedElementKinds(arrayListOf(entity, null), arrayListOf(entity, null))
        val id = writer.store(input)

        val entityType = registry.layoutFor(Entity::class).id
        val containerType = registry.layoutFor(ArrayList::class).id
        val inlineRecord = store.get(registry.identityStrategy.getId(input.inlineValues))
        val referenceRecord = store.get(registry.identityStrategy.getId(input.references))
        assertEquals(StoredType(containerType, StoredTypeRef(entityType, true, TypeKind.ValueType)), inlineRecord.type)
        assertEquals(StoredType(containerType, StoredTypeRef(entityType, true, TypeKind.ReferenceType)), referenceRecord.type)
        assertEquals(Int.SIZE_BYTES * 2 + Byte.SIZE_BYTES * 2, inlineRecord.bytes.size)
        assertEquals(Int.SIZE_BYTES + Long.SIZE_BYTES * 2 + Byte.SIZE_BYTES * 2, referenceRecord.bytes.size)
        assertEquals(4, store.size)

        val reader = SerializerContextBuilder(registry).build(store)
        val restored = reader.load(id, MixedElementKinds::class)
        assertEquals(listOf(42, null), restored.inlineValues.map { it?.number })
        assertEquals(listOf(42, null), restored.references.map { it?.number })
        assertNotSame(restored.references.first(), restored.inlineValues.first())
    }

    @Test
    fun overridesThePropertyKindIndependentlyOfItsElementKind() {
        val registry = ClassRegistryBuilder().apply {
            valueClass(Entity::class) {}
            valueClass(ArrayList::class) {}
            referenceClass(MixedPropertyKinds::class) {
                property(MixedPropertyKinds::storedList) {
                    typeKind = TypeKind.ReferenceType
                }
            }
        }.build()
        val store = MemoryStore()
        val builder = SerializerContextBuilder(registry)
        builder.getOrCreateSerializer(registry.layoutFor(MixedPropertyKinds::class))
        val writer = builder.build(store)
        val entity = Entity(42)
        val input = MixedPropertyKinds(arrayListOf(entity), arrayListOf(entity))
        val id = writer.store(input)

        assertEquals(2, store.size)
        val storedListId = registry.identityStrategy.getId(input.storedList)
        val record = store.get(storedListId)
        assertEquals(StoredTypeRef(registry.layoutFor(Entity::class).id, false, TypeKind.ValueType), record.type.elementType)

        val payload = ByteBufferDataSource(ByteBuffer.wrap(store.get(id).bytes))
        assertEquals(registry.layoutFor(ArrayList::class).id, payload.getUuid())
        assertEquals(1, payload.getInt())
        assertEquals(42, payload.getInt())
        assertEquals(storedListId, payload.getUuid())

        val restored = SerializerContextBuilder(registry).build(store).load(id, MixedPropertyKinds::class)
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

    private class MemoryStore : ObjectStore {
        private val records = mutableMapOf<UUID, StoredObject>()
        val size: Int get() = records.size

        override fun store(id: UUID, type: StoredType, value: ByteArray) {
            records[id] = StoredObject(type, value)
        }

        override fun get(id: UUID): StoredObject = records.getValue(id)
    }
}
