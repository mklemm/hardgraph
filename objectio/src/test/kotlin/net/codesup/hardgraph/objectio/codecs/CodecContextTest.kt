package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.codecs.impl.ValueConstructorObjectBuilderStrategy
import net.codesup.hardgraph.objectio.codecs.impl.PrimitiveCodecs
import net.codesup.hardgraph.objectio.codecs.impl.createDefaultRegistry
import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.ClassRegistry
import net.codesup.hardgraph.objectio.meta.ClassRegistryBuilder
import net.codesup.hardgraph.objectio.meta.ClassRegistryData
import net.codesup.hardgraph.objectio.meta.TypeRef
import net.codesup.hardgraph.objectio.meta.TypeKind
import net.codesup.hardgraph.objectio.meta.createTypeRef
import net.codesup.hardgraph.objectio.store.ObjectStore
import net.codesup.hardgraph.objectio.store.StoredObject
import net.codesup.hardgraph.objectio.store.StoredType
import net.codesup.hardgraph.objectio.store.StoredTypeRef
import net.codesup.hardgraph.objectio.stream.StreamDataSource
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame

class CodecContextTest {
    @Test
    fun layoutBuildSkipsUnselectedGenericProperties() {
        val registry = createDefaultRegistry {
            referenceClass(HasIndex::class) {}
            referenceClass(ClassRegistry::class) {}
        }
        assertEquals(listOf("name"), registry.layoutFor(HasIndex::class).propertyLayouts.map { it.prop.name })
        assertEquals(
            setOf("classes", "identityStrategy", "objectBuilderStrategy"),
            registry.layoutFor(ClassRegistry::class).propertyLayouts.map { it.prop.name }.toSet(),
        )
    }

    @Test
    fun registryDataRoundTripsAndExposesFactoryRestorationBlocker() {
        val bootstrap = createDefaultRegistry {
            referenceClass(ClassRegistryData::class) {}
            simpleValueClasses { ser<TypeKind>({ putString(it.name) }, { TypeKind.valueOf(getString()) }) }
        }
        val application = ClassRegistryBuilder().apply {
            referenceClass(RegistryRoundTripValue::class) {}
        }.build()
        val store = MemoryStore()
        val builder = CodecContextBuilder(bootstrap)
        val codec = builder.getOrCreateCodec(bootstrap.layoutFor(ClassRegistryData::class))
        val data = application.data()
        val id = builder.build(store).store(data, codec)

        val restoredData = CodecContextBuilder(bootstrap).build(store).load(id, ClassRegistryData::class)
        assertEquals(data, restoredData)
        val failure = assertFailsWith<IllegalArgumentException> { ClassRegistry.fromData(restoredData) }
        assertContains(checkNotNull(failure.message), "Callable expects 3 arguments, but 0 were provided")
    }

    @Test
    fun mapsRoundTripInlineAndAsStoredEntrySequences() {
        val registry = ClassRegistryBuilder().apply {
            referenceClass(MapHolder::class) {
                property(MapHolder::stored) { typeKind = TypeKind.ReferenceType }
            }
        }.build()
        val store = MemoryStore()
        val builder = CodecContextBuilder(registry)
        val codec = builder.getOrCreateCodec(registry.layoutFor(MapHolder::class))
        val context = builder.build(store)
        val input = MapHolder(
            hashMapOf("hash" to 5),
            linkedMapOf(null to 2, "z" to null, "a" to 3),
            linkedMapOf("second" to 2, "first" to null),
        )
        val id = context.store(input, codec)
        val reader = CodecContextBuilder(registry).build(store)
        val result = reader.load(id, MapHolder::class)
        assertEquals(input.hash, result.hash)
        assertEquals(input.inline.entries.toList(), result.inline.entries.toList())
        assertEquals(input.stored.entries.toList(), result.stored.entries.toList())

        val storedId = registry.identityStrategy.getId(input.stored)
        val record = store.get(storedId)
        assertEquals(
            StoredTypeRef(checkNotNull(PrimitiveCodecs.idFor(String::class)), false, TypeKind.Primitive),
            record.type.mapKeyType,
        )
        assertEquals(
            StoredTypeRef(checkNotNull(PrimitiveCodecs.idFor(Int::class)), true, TypeKind.Primitive),
            record.type.elementType,
        )
        StreamDataSource(ByteArrayInputStream(record.bytes)).use {
            assertEquals(2, it.getInt())
            assertEquals("second", it.getString())
            assertEquals(2, it.getNullableInt())
            assertEquals("first", it.getString())
            assertNull(it.getNullableInt())
        }
        assertEquals(result.stored.entries.toList(), reader.load(storedId, LinkedHashMap::class).entries.toList())

        for (inlineMap in listOf<Map<String?, Int?>>(emptyMap(), mapOf("single" to 1))) {
            val singleton = context.store(MapHolder(hashMapOf(), inlineMap, linkedMapOf()), codec)
            assertEquals(inlineMap, reader.load(singleton, MapHolder::class).inline)
        }
    }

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
            assertEquals("leaf", it.getString())
            assertEquals(42, it.getInt())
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
            assertEquals(UInt.MAX_VALUE, it.getNullableUInt())
            assertEquals(42, it.getInt())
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
    class HasIndex(val name: String) {
        val index: Map<*, *> = emptyMap<String, Int>()
    }

    class MapHolder(
        val hash: HashMap<String, Int>,
        val inline: Map<String?, Int?>,
        val stored: LinkedHashMap<String, Int?>,
    )
}

internal data class RegistryRoundTripValue(val name: String)
