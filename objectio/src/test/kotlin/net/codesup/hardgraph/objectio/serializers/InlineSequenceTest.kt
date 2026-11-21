package net.codesup.hardgraph.objectio.serializers

import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.ClassRegistry
import net.codesup.hardgraph.objectio.meta.SequencePropertyLayout
import net.codesup.hardgraph.objectio.serializers.def.InlineSequenceObjectBuilderStrategy
import net.codesup.hardgraph.objectio.serializers.def.InlineSequenceSerializerFactory
import net.codesup.hardgraph.objectio.store.ObjectStore
import net.codesup.hardgraph.objectio.store.StoredObject
import java.math.BigDecimal
import java.math.BigInteger
import java.nio.ByteBuffer
import java.util.UUID
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame

class InlineSequenceTest {
    @Test
    fun arraysAndListsUseTheElementTypesOfTheirOwningProperties() {
        val boundElementClasses = mutableSetOf<KClass<out Any>>()

        val registry = ClassRegistry.build {
            referenceClass(Sequences::class) {}
            valueClass(ArrayList::class) {
                setSerializerFactory(recordingFactory(boundElementClasses))
            }
            valueClasses(CharArray::class, ByteArray::class, ShortArray::class, IntArray::class, LongArray::class, FloatArray::class, DoubleArray::class, BooleanArray::class, Array<Any>::class) {
                setSerializerFactory(InlineSequenceSerializerFactory())
                setObjectBuilderFactory(InlineSequenceObjectBuilderStrategy.factory(kClass))
            }

            valueClass<BigDecimal> {
                encoder { context, value ->
                    putInt(value.precision())
                    putInt(value.scale())
                    putBytes(value.unscaledValue().toByteArray())
                }
            }

            valueClass<BigInteger> {
                encoder { context,value ->
                    putBytes(value.toByteArray())
                }
            }
        }
        val store = MemoryStore()
        val builder = SerializerContextBuilder(registry)
        builder.getOrCreateSerializer(registry.layoutFor(Sequences::class))
        assertEquals(setOf<KClass<out Any>>(Int::class, String::class), boundElementClasses)
        val context = builder.build(store)

        val input = Sequences(
            arrayOf("first", null),
            arrayListOf(1, null, 3),
            arrayOf(arrayListOf("nested"), arrayListOf()),
            null,
        )
        val id = context.store(input)
        val restored = context.load(id, Sequences::class)
        assertContentEquals(input.array, restored.array)
        assertEquals(input.array.javaClass, restored.array.javaClass)
        assertEquals(input.list, restored.list)
        assertContentEquals(input.nested, restored.nested)
        assertEquals(input.nested.javaClass, restored.nested.javaClass)
        assertNull(restored.optional)
        assertEquals(1, store.size)

        ByteBuffer.wrap(store.get(id).bytes).putInt(-1)
        assertFailsWith<IllegalArgumentException> { context.load(id, Sequences::class) }
    }

    @Test
    fun sequenceElementsUseStoredReferencesOrInlineRuntimeTypes() {
        val registry = ClassRegistry.build {
            referenceClass(Objects::class) {}
            referenceClass(Entity::class) {}
            valueClass(Value::class) {}
            valueClass(DerivedValue::class) {}
        }
        val store = MemoryStore()
        val builder = SerializerContextBuilder(registry)
        builder.getOrCreateSerializer(registry.layoutFor(Objects::class))
        builder.getOrCreateSerializer(registry.layoutFor(DerivedValue::class))
        val context = builder.build(store)

        val entity = Entity(27)
        val id = context.store(Objects(arrayOf(entity, null, entity), arrayListOf(DerivedValue(4), null)))
        val restored = context.load(id, Objects::class)
        assertEquals(27, restored.entities[0]?.number)
        assertNull(restored.entities[1])
        assertSame(restored.entities[0], restored.entities[2])
        assertEquals(4, assertIs<DerivedValue>(restored.values[0]).number)
        assertNull(restored.values[1])
        assertEquals(2, store.size)
    }

    class Sequences(
        val array: Array<String?>,
        val list: ArrayList<Int?>,
        val nested: Array<ArrayList<String>>,
        val optional: Array<Int>?,
    )

    class Objects(val entities: Array<Entity?>, val values: ArrayList<Value?>)
    class Entity(val number: Int)
    open class Value
    class DerivedValue(val number: Int) : Value()

    private fun <T : Any> recordingFactory(boundElementClasses: MutableSet<KClass<out Any>>): SerializerFactory<T> {
        val default = InlineSequenceSerializerFactory<T>()
        return object : SerializerFactory<T> by default {
            override fun createSequenceSerializer(
                serializerContextBuilder: SerializerContextBuilder,
                classLayout: ClassLayout<T>,
                sequence: SequencePropertyLayout<T>,
            ): Serializer<T> {
                boundElementClasses.add(sequence.elementType.rawClass)
                return default.createSequenceSerializer(serializerContextBuilder, classLayout, sequence)
            }
        }
    }

    private class MemoryStore : ObjectStore {
        private val records = mutableMapOf<UUID, StoredObject>()
        val size: Int get() = records.size

        override fun store(id: UUID, typeId: UUID, value: ByteArray) {
            records[id] = StoredObject(typeId, value)
        }

        override fun get(id: UUID): StoredObject = records.getValue(id)
    }
}
