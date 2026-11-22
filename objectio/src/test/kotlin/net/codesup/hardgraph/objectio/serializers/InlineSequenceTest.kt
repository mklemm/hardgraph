package net.codesup.hardgraph.objectio.serializers

import net.codesup.hardgraph.objectio.buffer.ByteBufferDataSource
import net.codesup.hardgraph.objectio.meta.ClassRegistryBuilder
import net.codesup.hardgraph.objectio.serializers.def.InlineSequenceObjectBuilderStrategy
import net.codesup.hardgraph.objectio.store.ObjectStore
import net.codesup.hardgraph.objectio.store.StoredObject
import java.nio.ByteBuffer
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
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

        override fun store(id: UUID, typeId: UUID, value: ByteArray) {
            records[id] = StoredObject(typeId, value)
        }

        override fun get(id: UUID): StoredObject = records.getValue(id)
    }
}
