package net.codesup.hardgraph.objectio.serializers

import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.ClassRegistry
import net.codesup.hardgraph.objectio.meta.ClassRegistryBuilder
import net.codesup.hardgraph.objectio.meta.TypeRef
import net.codesup.hardgraph.objectio.store.ObjectStore
import net.codesup.hardgraph.objectio.store.StoredObject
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

class SerializerContextTest {
    @Test
    fun typedLookupRejectsTheWrongClassEvenWhenTheUuidMatches() {
        val builder = ClassRegistryBuilder()
        val ref = TypeRef.fromProperty(Holder::value, builder)
        builder.referenceClass(Leaf::class) {}
        val registry = builder.build()
        val leaf = registry.layoutFor(Leaf::class)
        val conflictingLayout = ClassLayout(
            ref.typeId, leaf.kClass, leaf.isValue, leaf.supertypes,
            leaf.propertyLayouts, leaf.serializerFactory, leaf.objectBuilderFactory,
        )
        val conflictingRegistry = ClassRegistry(
            registry.identityStrategy, registry.objectBuilderStrategy, listOf(conflictingLayout),
        )

        assertEquals(Base::class, registry.layoutFor(ref).kClass)
        assertFailsWith<IllegalArgumentException> { conflictingRegistry.layoutFor(ref) }
    }

    @Test
    fun storedReferencesUseOnlyUuidsAndResolveTypeFromStoreMetadata() {
        val registry = ClassRegistryBuilder().apply {
            referenceClass(Holder::class) {}
            referenceClass(Leaf::class) {}
        }.build()
        val store = MemoryStore()
        val builder = SerializerContextBuilder(registry)
        val holderLayout = registry.layoutFor(Holder::class)
        val leafLayout = registry.layoutFor(Leaf::class)
        builder.getOrCreateSerializer(holderLayout)
        builder.getOrCreateSerializer(leafLayout)
        val context = builder.build(store)

        val leaf = Leaf(UInt.MAX_VALUE, 42)
        val holderId = context.store(Holder(leaf, leaf))
        val leafId = registry.identityStrategy.getId(leaf)
        val holderRecord = store.get(holderId)
        assertEquals(holderLayout.id, holderRecord.typeId)
        assertEquals(Byte.SIZE_BYTES + 4 * Long.SIZE_BYTES, holderRecord.bytes.size)
        StreamDataSource(ByteArrayInputStream(holderRecord.bytes)).use {
            assertEquals(leafId, it.getNullableUuid())
            assertEquals(leafId, it.getUuid())
        }
        val leafRecord = store.get(leafId)
        assertEquals(leafLayout.id, leafRecord.typeId)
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
        store.store(leafId, holderLayout.id, leafRecord.bytes)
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
        val builder = SerializerContextBuilder(registry)
        val serializer = builder.getOrCreateSerializer(holder)
        builder.getOrCreateSerializer(leaf)
        val context = builder.build(store)

        val id = context.store(InlineHolder(Leaf(7u), Leaf(null)), serializer)
        val restored = context.load(id, serializer)
        assertEquals(7u, assertIs<Leaf>(restored.openValue).number)
        assertNull(assertIs<Leaf>(restored.storedFinalValue).number)

        val nullId = context.store(InlineHolder(null, null), serializer)
        val restoredNulls = context.load(nullId, serializer)
        assertNull(restoredNulls.openValue)
        assertNull(restoredNulls.storedFinalValue)

        val encoded = ByteBuffer.wrap(store.get(id).bytes)
        encoded.position(Byte.SIZE_BYTES) // Presence byte
        assertEquals(leaf.id, UUID(encoded.long, encoded.long))
        encoded.position(Byte.SIZE_BYTES)
        encoded.putLong(holder.id.mostSignificantBits).putLong(holder.id.leastSignificantBits)
        assertFailsWith<IllegalArgumentException> { context.load(id, serializer) }
    }

    private class MemoryStore : ObjectStore {
        private val records = mutableMapOf<UUID, StoredObject>()

        override fun store(id: UUID, typeId: UUID, value: ByteArray) {
            records[id] = StoredObject(typeId, value)
        }

        override fun get(id: UUID): StoredObject = records.getValue(id)
    }

    open class Base(val inherited: Int)
    open class Middle(inherited: Int) : Base(inherited)
    class Leaf(val number: UInt?, inherited: Int = 0) : Middle(inherited)
    class Holder(val sameValue: Leaf?, val value: Base)
    class InlineHolder(val openValue: Base?, val storedFinalValue: Leaf?)
}
