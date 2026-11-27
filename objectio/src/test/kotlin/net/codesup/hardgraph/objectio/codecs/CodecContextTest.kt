/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.IdentityManager
import net.codesup.hardgraph.objectio.codecs.impl.ReferenceTableIdentityManager
import net.codesup.hardgraph.objectio.store.VersionId
import net.codesup.hardgraph.objectio.store.getVersionId
import net.codesup.hardgraph.objectio.codecs.impl.PrimitiveCodecs
import net.codesup.hardgraph.objectio.codecs.impl.ValueConstructorObjectBuilderStrategy
import net.codesup.hardgraph.objectio.meta.ClassRegistry
import net.codesup.hardgraph.objectio.meta.TypeKind
import net.codesup.hardgraph.objectio.store.StoredType
import net.codesup.hardgraph.objectio.meta.persistent.StoredTypeRef
import net.codesup.hardgraph.objectio.stream.StreamDataSource
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.util.*
import kotlin.test.*

/**
 * Exercises codec selection and graph reconstruction through the same context operations
 * available to application codecs.
 */
class CodecContextTest {
    @Test
    fun usesTheSameSingletonForReferencesAndInlineValues() {
        testClasses {
            referenceClass<PrivateMarker>()
            referenceClass<SingletonHolder> {
                property(SingletonHolder::inline) { typeKind = TypeKind.ValueType }
            }
        }.use { (session) ->
            val singletonId = session.put(PrivateMarker)
            val holderId = session.put(SingletonHolder(PrivateMarker, PrivateMarker))
            val restored = session.get(holderId, SingletonHolder::class)
            assertSame(PrivateMarker, restored.byReference)
            assertSame(PrivateMarker, restored.inline)
            assertEquals(singletonId, session.put(PrivateMarker))
        }
    }

    @Test
    fun assignsEachDecodedRecordIdOnce() {
        val identities = ReferenceTableIdentityManager<Any>()
        val assignments = mutableListOf<Pair<VersionId, Any>>()
        val manager = object : IdentityManager<Any> by identities {
            override fun assignId(any: Any, id: VersionId) {
                assignments.add(id to any)
                identities.assignId(any, id)
            }
        }
        testClasses {
            referenceClass<PrivateMarker> { identityManager(manager) }
            referenceClass<SingletonHolder> {
                identityManager(manager)
                property(SingletonHolder::inline) { typeKind = TypeKind.ValueType }
            }
        }.use { (writer) ->
            val markerId = writer.put(PrivateMarker)
            val holderId = writer.put(SingletonHolder(PrivateMarker, PrivateMarker))
            writer.commit()
            assignments.clear()

            writer.service.session().use { reader ->
                val holder = reader.get(holderId, SingletonHolder::class)
                assertSame(PrivateMarker, holder.byReference)
                assertSame(PrivateMarker, holder.inline)
                assertSame(holder, reader.get(holderId, SingletonHolder::class))
                assertSame(PrivateMarker, reader.get(markerId, PrivateMarker::class))
                assertEquals(2, assignments.size)
                assertSame(holder, assignments.single { it.first == holderId }.second)
                assertSame(PrivateMarker, assignments.single { it.first == markerId }.second)
            }
        }
    }

    interface Marker
    private data object PrivateMarker : Marker
    data class SingletonHolder(val byReference: Marker, val inline: Marker)

    @Test
    fun layoutBuildSkipsUnselectedGenericProperties() {
        val registry = ClassRegistry.build {
            referenceClass(HasIndex::class) {}
            referenceClass(ClassRegistry::class) {}
        }
        assertEquals(listOf("name"), registry.layoutFor(HasIndex::class).propertyLayouts.map { it.prop.name })
        assertEquals(
            setOf("classes"),
            registry.layoutFor(ClassRegistry::class).propertyLayouts.map { it.prop.name }.toSet(),
        )
    }

    @Test
    fun mapsRoundTripInlineAndAsStoredEntrySequences() {
        val (store, classRegistry, registry, context) = testClasses {
            referenceClass(MapHolder::class) {
                property(MapHolder::stored) { typeKind = TypeKind.ReferenceType }
            }
        }
        val codec = registry.find(classRegistry.layoutFor(MapHolder::class))!!
        val input = MapHolder(
            hashMapOf("hash" to 5),
            linkedMapOf(null to 2, "z" to null, "a" to 3),
            linkedMapOf("second" to 2, "first" to null),
        )
        val id = context.store(input, codec)
        val reader = context
        val result = reader.load(id, MapHolder::class)
        assertEquals(input.hash, result.hash)
        assertEquals(input.inline.entries.toList(), result.inline.entries.toList())
        assertEquals(input.stored.entries.toList(), result.stored.entries.toList())

        val storedId = classRegistry.layoutFor(LinkedHashMap::class).identityManager.obtainId(input.stored)
        val record = store.storeSession.load(storedId)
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
        val (store, registry, codecRegistry, context) = testClasses {
            referenceClass(SelectedFields::class) {
                setObjectBuilderFactory(object : ObjectBuilderFactory<SelectedFields> by constructorFactory {
                    override fun resolveProperties() = setOf(SelectedFields::kept)
                })
            }
        }
        val codec = codecRegistry.find(registry.layoutFor(SelectedFields::class))!!

        val id = context.store(SelectedFields(42, "discarded"), codec)
        assertEquals(Int.SIZE_BYTES, store.storeSession.load(id).bytes.size)
        val restored = context.load(id, codec)
        assertEquals(42, restored.kept)
        assertEquals("default", restored.omitted)
    }

    @Test
    fun encodesInheritedPropertiesSelectedByTheConcreteConstructor() {
        val (session, registry, codecs, context) = testClasses {
            referenceClass(ConstructorLeaf::class) {}
        }
        val layout = registry.layoutFor(ConstructorLeaf::class)
        assertEquals(
            setOf("inherited", "label"),
            layout.objectBuilderFactory.resolveProperties().map { it.name }.toSet()
        )
        val codec = checkNotNull(codecs.find(layout))
        val id = context.store(ConstructorLeaf(42, "leaf"), codec)

        val payload = ByteArrayInputStream(session.storeSession.load(id).bytes)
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
    fun storedReferencesUseExactVersionIdsAndResolveTypeFromStoreMetadata() {
        val (session, registry, _, context) = testClasses {
            referenceClass(Holder::class) {}
            referenceClass(Leaf::class) {}
        }
        val store = session.storeSession
        val holderLayout = registry.layoutFor(Holder::class)
        val leafLayout = registry.layoutFor(Leaf::class)

        val leaf = Leaf(UInt.MAX_VALUE, 42)
        val holderId = context.store(Holder(leaf, leaf))
        val leafId = registry.layoutFor(Leaf::class).identityManager.obtainId(leaf)
        val holderRecord = store.load(holderId)
        assertEquals(holderLayout.id, holderRecord.type.typeId)
        assertEquals(Byte.SIZE_BYTES + 2 * 32, holderRecord.bytes.size)
        StreamDataSource(ByteArrayInputStream(holderRecord.bytes)).use {
            assertEquals(leafId, it.nullable { getVersionId() })
            assertEquals(leafId, it.getVersionId())
        }
        val leafRecord = store.load(leafId)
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
        (store as MemoryStore.MemorySession).corruptRecord(leafId, StoredType(holderLayout.id), leafRecord.bytes)
        assertFailsWith<IllegalArgumentException> { context.forPartition(context.partition).load(openOnlyId, Holder::class) }
    }

    @Test
    fun resolvesInlineRuntimeTypesAndRejectsAnIncompatibleTypeId() {
        val (session, registry, codecs, context) = testClasses {
            referenceClass(InlineHolder::class) {}
            valueClass(Base::class) {}
            valueClass(Leaf::class) {}
        }
        val leaf = registry.layoutFor(Leaf::class)
        val holder = registry.layoutFor(InlineHolder::class)
        val codec = checkNotNull(codecs.find(holder))
        val store = session.storeSession

        val id = context.store(InlineHolder(Leaf(7u), Leaf(null)), codec)
        val restored = context.load(id, codec)
        assertEquals(7u, assertIs<Leaf>(restored.openValue).number)
        assertNull(assertIs<Leaf>(restored.storedFinalValue).number)

        val nullId = context.store(InlineHolder(null, null), codec)
        val restoredNulls = context.load(nullId, codec)
        assertNull(restoredNulls.openValue)
        assertNull(restoredNulls.storedFinalValue)

        val record = store.load(id)
        val encoded = ByteBuffer.wrap(record.bytes)
        encoded.position(Byte.SIZE_BYTES) // Presence byte
        assertEquals(leaf.id, VersionId(UUID(encoded.long, encoded.long), UUID(encoded.long, encoded.long)))
        encoded.position(Byte.SIZE_BYTES)
        encoded.putLong(holder.id.objectId.mostSignificantBits).putLong(holder.id.objectId.leastSignificantBits)
            .putLong(holder.id.revisionId.mostSignificantBits).putLong(holder.id.revisionId.leastSignificantBits)
        (store as MemoryStore.MemorySession).corruptRecord(id, record.type, record.bytes)
        assertFailsWith<IllegalArgumentException> { context.forPartition(context.partition).load(id, codec) }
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
