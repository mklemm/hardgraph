package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.codecs.impl.ValueConstructorObjectBuilderStrategy
import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.ClassRegistry
import net.codesup.hardgraph.objectio.meta.ClassRegistryBuilder
import net.codesup.hardgraph.objectio.meta.TypeRef
import net.codesup.hardgraph.objectio.meta.createTypeRef
import net.codesup.hardgraph.objectio.store.ObjectStore
import net.codesup.hardgraph.objectio.store.StoredObject
import net.codesup.hardgraph.objectio.store.StoredType
import net.codesup.hardgraph.objectio.stream.StreamDataSource
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame

class CodecContextTest {
    @Test
    fun honorsThePropertySelectionOfACustomBuilderFactory() {
        val constructorFactory = ValueConstructorObjectBuilderStrategy().factory(SelectedFields::class)
        val registry = ClassRegistryBuilder().apply {
            referenceClass(SelectedFields::class) {
                setObjectBuilderFactory(object : ObjectBuilderFactory<SelectedFields> by constructorFactory {
                    override fun resolveProperties() = setOf(SelectedFields::kept)
                })
            }
        }.build()
        val store = MemoryStore()
        val builder = CodecContextBuilder(registry)
        val codec = builder.getOrCreateCodec(registry.layoutFor(SelectedFields::class))
        val context = builder.build(store)

        val id = context.store(SelectedFields(42, "discarded"), codec)
        assertEquals(Int.SIZE_BYTES, store.get(id).bytes.size)
        val restored = context.load(id, codec)
        assertEquals(42, restored.kept)
        assertEquals("default", restored.omitted)
    }

    @Test
    fun encodesInheritedPropertiesSelectedByTheConcreteConstructor() {
        val registry = ClassRegistryBuilder().apply {
            referenceClass(ConstructorLeaf::class) {}
        }.build()
        val layout = registry.layoutFor(ConstructorLeaf::class)
        assertEquals(setOf("inherited", "label"), layout.objectBuilderFactory.resolveProperties().map { it.name }.toSet())
        val store = MemoryStore()
        val builder = CodecContextBuilder(registry)
        val codec = builder.getOrCreateCodec(layout)
        val context = builder.build(store)
        val id = context.store(ConstructorLeaf(42, "leaf"), codec)

        val payload = ByteArrayInputStream(store.get(id).bytes)
        StreamDataSource(payload).use {
            assertEquals(42, it.getInt())
            assertEquals("leaf", it.getString())
            assertEquals(-1, payload.read())
        }

        val restored = context.load(id, codec)
        assertEquals(42, restored.inherited)
        assertEquals("leaf", restored.label)
        assertEquals(91, restored.fixed)
        assertEquals(133, restored.computed)
    }

    @Test
    fun storedReferencesUseOnlyUuidsAndResolveTypeFromStoreMetadata() {
        val registry = ClassRegistryBuilder().apply {
            referenceClass(Holder::class) {}
            referenceClass(Leaf::class) {}
        }.build()
        val store = MemoryStore()
        val builder = CodecContextBuilder(registry)
        val holderLayout = registry.layoutFor(Holder::class)
        val leafLayout = registry.layoutFor(Leaf::class)
        builder.getOrCreateCodec(holderLayout)
        builder.getOrCreateCodec(leafLayout)
        val context = builder.build(store)

        val leaf = Leaf(UInt.MAX_VALUE, 42)
        val holderId = context.store(Holder(leaf, leaf))
        val leafId = registry.identityStrategy.getId(leaf)
        val holderRecord = store.get(holderId)
        assertEquals(holderLayout.id, holderRecord.type.typeId)
        assertEquals(Byte.SIZE_BYTES + 4 * Long.SIZE_BYTES, holderRecord.bytes.size)
        StreamDataSource(ByteArrayInputStream(holderRecord.bytes)).use {
            assertEquals(leafId, it.getNullableUuid())
            assertEquals(leafId, it.getUuid())
        }
        val leafRecord = store.get(leafId)
        assertEquals(leafLayout.id, leafRecord.type.typeId)
        StreamDataSource(ByteArrayInputStream(leafRecord.bytes)).use {
            assertEquals(42, it.getInt())
            assertEquals(UInt.MAX_VALUE, it.getNullableUInt())
        }
        val restored = context.load(holderId, Holder::class)
        val restoredLeaf = assertIs<Leaf>(restored.value)
        assertEquals(UInt.MAX_VALUE, restoredLeaf.number)
        assertEquals(42, restoredLeaf.inherited)
        assertSame(restoredLeaf, restored.sameValue)

        val openOnlyId = context.store(Holder(null, leaf))
        assertEquals(42, assertIs<Leaf>(context.load(openOnlyId, Holder::class).value).inherited)
        store.store(leafId, StoredType(holderLayout.id), leafRecord.bytes)
        assertFailsWith<IllegalArgumentException> { context.load(openOnlyId, Holder::class) }
    }

    @Test
    fun resolvesInlineRuntimeTypesAndRejectsAnIncompatibleTypeId() {
        val registry = ClassRegistryBuilder().apply {
            referenceClass(InlineHolder::class) {}
            valueClass(Base::class) {}
            valueClass(Leaf::class) {}
        }.build()
        val leaf = registry.layoutFor(Leaf::class)
        val holder = registry.layoutFor(InlineHolder::class)
        val store = MemoryStore()
        val builder = CodecContextBuilder(registry)
        val codec = builder.getOrCreateCodec(holder)
        builder.getOrCreateCodec(leaf)
        val context = builder.build(store)

        val id = context.store(InlineHolder(Leaf(7u), Leaf(null)), codec)
        val restored = context.load(id, codec)
        assertEquals(7u, assertIs<Leaf>(restored.openValue).number)
        assertNull(assertIs<Leaf>(restored.storedFinalValue).number)

        val nullId = context.store(InlineHolder(null, null), codec)
        val restoredNulls = context.load(nullId, codec)
        assertNull(restoredNulls.openValue)
        assertNull(restoredNulls.storedFinalValue)

        val encoded = ByteBuffer.wrap(store.get(id).bytes)
        encoded.position(Byte.SIZE_BYTES) // Presence byte
        assertEquals(leaf.id, UUID(encoded.long, encoded.long))
        encoded.position(Byte.SIZE_BYTES)
        encoded.putLong(holder.id.mostSignificantBits).putLong(holder.id.leastSignificantBits)
        assertFailsWith<IllegalArgumentException> { context.load(id, codec) }
    }

    private class MemoryStore : ObjectStore {
        private val records = mutableMapOf<UUID, StoredObject>()

        override fun store(id: UUID, type: StoredType, value: ByteArray) {
            records[id] = StoredObject(type, value)
        }

        override fun get(id: UUID): StoredObject = records.getValue(id)
    }

    open class Base(val inherited: Int)
    open class Middle(inherited: Int) : Base(inherited)
    class Leaf(val number: UInt?, inherited: Int = 0) : Middle(inherited)
    class Holder(val sameValue: Leaf?, val value: Base)
    class InlineHolder(val openValue: Base?, val storedFinalValue: Leaf?)
    open class ConstructorBase(val inherited: Int, val fixed: Int) {
        val computed: Int get() = inherited + fixed
    }
    open class ConstructorMiddle(inherited: Int) : ConstructorBase(inherited, 91)
    class ConstructorLeaf(inherited: Int, val label: String) : ConstructorMiddle(inherited)
    class SelectedFields(val kept: Int, val omitted: String = "default")
}
