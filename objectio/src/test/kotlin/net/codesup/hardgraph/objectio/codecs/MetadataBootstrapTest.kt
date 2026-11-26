/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.meta.persistent.PayloadEncoding
import net.codesup.hardgraph.objectio.store.VersionId
import net.codesup.hardgraph.objectio.buffer.ByteBufferDataSink
import net.codesup.hardgraph.objectio.buffer.ByteBufferDataSource
import net.codesup.hardgraph.objectio.meta.persistent.StoredClassLayout
import net.codesup.hardgraph.objectio.meta.ClassRegistry
import net.codesup.hardgraph.objectio.meta.ClassRegistryBuilder
import net.codesup.hardgraph.objectio.meta.persistent.StoredClassLayoutStructure
import net.codesup.hardgraph.objectio.meta.persistent.StoredClassRegistry
import net.codesup.hardgraph.objectio.meta.persistent.StoredPropertyLayout
import net.codesup.hardgraph.objectio.meta.TypeKind
import net.codesup.hardgraph.objectio.meta.TypeRefTarget
import net.codesup.hardgraph.objectio.meta.TypeRef
import net.codesup.hardgraph.objectio.meta.persistent.RegistryMetadata
import net.codesup.hardgraph.objectio.store.StorePartition
import net.codesup.hardgraph.objectio.meta.persistent.StoredTypeRef
import net.codesup.hardgraph.objectio.meta.persistent.fixedClassRegistryVersionId
import net.codesup.hardgraph.objectio.meta.persistent.getStoredTypeRef
import net.codesup.hardgraph.objectio.meta.persistent.putStoredTypeRef
import net.codesup.hardgraph.objectio.store.StoredObject
import net.codesup.hardgraph.objectio.meta.persistent.metaConfig
import net.codesup.hardgraph.objectio.store.objectStore
import java.nio.BufferUnderflowException
import java.nio.ByteBuffer
import java.util.UUID
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertSame

/**
 * Verifies that bootstrap codecs persist and restore layout descriptors and their dependencies
 * across registry construction.
 */
class MetadataBootstrapTest {
    @Test
    fun restoresStarAsTheExistingSingletonAfterReopen() {
        val objects = mutableMapOf<VersionId, StoredObject>()
        val metadata = mutableMapOf<VersionId, StoredObject>()
        val heads = mutableMapOf<String, VersionId>()
        val id = MemoryStore(objects, metadata, heads).use { store ->
            store.objectStore().session().use { session ->
                session.put(TypeRefTarget.Star).also { session.commit() }
            }
        }

        MemoryStore(objects, metadata, heads).use { store ->
            store.objectStore().session().use { session ->
                assertSame(TypeRefTarget.Star, session.get(id, TypeRefTarget.Star::class))
                assertEquals(id, session.put(TypeRefTarget.Star))
            }
        }
    }

    @Test
    fun usesTheSameMetadataTypeIdsOnTheWireAcrossRegistries() {
        val wireTypes = listOf(
            StoredClassLayout::class,
            TypeRefTarget.Layout::class,
            TypeRefTarget.Parameter::class,
            TypeRefTarget.Star::class,
            List::class,
            ArrayList::class,
        )

        fun openStoreAndReadLayoutIds() = MemoryStore().use { store ->
            val registry = store.objectStore().classRegistry
            assertFalse(registry.hasLayoutFor(StoredClassRegistry::class))
            wireTypes.associateWith { registry.layoutFor(it).id }
        }

        val ids = openStoreAndReadLayoutIds()
        assertEquals(fixedClassRegistryVersionId, ids.getValue(StoredClassLayout::class))
        assertEquals(wireTypes.size, ids.values.toSet().size)
        assertEquals(ids, openStoreAndReadLayoutIds())
        val bootstrap = ClassRegistry.build(ClassRegistryBuilder::metaConfig)
        assertFalse(bootstrap.hasLayoutFor(StoredClassRegistry::class))
        assertEquals(ids, wireTypes.associateWith { bootstrap.layoutFor(it).id })
    }

    @Test
    fun reopensMetadataWithAReferenceToTheUnchangedPreviousVersion() {
        val objects = mutableMapOf<VersionId, StoredObject>()
        val metadata = mutableMapOf<VersionId, StoredObject>()
        val heads = mutableMapOf<String, VersionId>()
        val old = StoredClassLayout(
            VersionId(UUID.randomUUID()),
            StoredClassLayoutStructure(Note::class.java.name, arrayListOf()),
            null,
        )
        val type = StoredTypeRef(
            VersionId(UUID.randomUUID()), false, TypeKind.ValueType,
            buildList {
                add(StoredTypeRef(TypeRefTarget.Parameter(0), false, null))
                add(StoredTypeRef(TypeRefTarget.Star, true, null))
            },
        )
        val current = StoredClassLayout(
            old.id.next(),
            StoredClassLayoutStructure(Note::class.java.name, listOf(StoredPropertyLayout("title", type))),
            old,
        )

        MemoryStore(objects, metadata, heads).use { store ->
            store.objectStore().session(StorePartition.Meta).use { session ->
                assertEquals(old.id, session.put(old))
                session.commit()
            }
        }
        val originalRecord = metadata.getValue(old.id)

        MemoryStore(objects, metadata, heads).use { store ->
            store.objectStore().session(StorePartition.Meta).use { session ->
                assertEquals(current.id, session.put(current))
                session.commit()
            }
        }
        assertSame(originalRecord, metadata.getValue(old.id))
        assertEquals(setOf(old.id, current.id), metadata.keys)

        MemoryStore(objects, metadata, heads).use { store ->
            val bootstrap = ClassRegistry.build(ClassRegistryBuilder::metaConfig)
            store.session().use { session ->
                val context = CodecContext(
                    bootstrap, bootstrap.createCodecs(), session, StorePartition.Meta,
                )
                val restored = context.load(current.id, StoredClassLayout::class)
                assertEquals(current, restored)
                assertSame(TypeRefTarget.Star, restored.layout.propertyLayouts.single().type.arguments[1].target)
            }
        }

        metadata.remove(old.id)
        MemoryStore(objects, metadata, heads).use { store ->
            assertFailsWith<NoSuchElementException> { store.session().use { RegistryMetadata(it).load() } }
        }
    }

    @Test
    fun reflectsNestedArgumentsAndUnboundParameterSlots() {
        val registry = ClassRegistry.build {
            referenceClasses(GenericHolder::class, TripleBox::class, Note::class)
            referenceClass(GenericHolder::class) {
                property(GenericHolder::value) { argumentTypeKind(TypeKind.ValueType, 1, 0) }
            }
        }
        val holderType = registry.layoutFor(GenericHolder::class).propertyLayouts.single().type
        assertEquals(3, holderType.arguments.size)
        val noteArgument = holderType.arguments[1].arguments.single()
        assertEquals(registry.layoutFor(Note::class).id, noteArgument.typeId)
        assertEquals(TypeKind.ValueType, noteArgument.typeKind)
        assertEquals(true, noteArgument.isNullable)

        val generic = registry.layoutFor(TripleBox::class)
        val properties = generic.propertyLayouts.associateBy { it.prop.name }
        assertEquals(TypeRef<Any>(TypeRefTarget.Parameter(0), false, null), properties.getValue("first").type)
        val secondType = properties.getValue("second").type
        assertEquals(TypeRef<Any>(TypeRefTarget.Parameter(1), true, null), secondType.arguments.single())
        assertEquals(TypeRef<Any>(TypeRefTarget.Parameter(2), false, null), properties.getValue("third").type)
        val stored = properties.getValue("second").toStoreVersion().type
        assertEquals(StoredTypeRef(TypeRefTarget.Parameter(1), true, null), stored.arguments.single())

        val buffer = ByteBuffer.allocate(128)
        ByteBufferDataSink(buffer).putStoredTypeRef(stored)
        buffer.flip()
        assertEquals(stored, ByteBufferDataSource(buffer).getStoredTypeRef())
        assertEquals(0, buffer.remaining())
    }

    @Test
    fun propertyKindOverridesSurviveSchemaRestorationAtIndependentArgumentPaths() {
        val initial = ClassRegistry.build {
            referenceClass<Links> {
                property(Links::map) {
                    kind(TypeKind.ValueType)
                    kind(TypeKind.SoftReferenceType, 0)
                    kind(TypeKind.ValueType, 1)
                }
            }
            referenceClass<GenericHolder> {
                property(GenericHolder::value) { kind(TypeKind.SoftReferenceType, 1, 0) }
            }
        }
        val history = StoredClassRegistry(initial.classes.map { checkNotNull(it.updatedVersion) })
        val restored = ClassRegistry.fromStored(history) { referenceClasses(Links::class, GenericHolder::class) }
        val note = restored.layoutFor(Note::class).id
        val map = restored.layoutFor(Links::class).propertyLayouts.single { it.prop.name == "map" }.type
        assertEquals(TypeKind.ValueType, map.typeKind)
        val (key, value) = map.arguments
        assertEquals(TypeKind.SoftReferenceType, key.typeKind)
        assertEquals(TypeRefTarget.History(note.objectId), key.target)
        assertEquals(TypeKind.ValueType, value.typeKind)
        assertEquals(TypeRefTarget.Layout(note), value.target)
        val nested = restored.layoutFor(GenericHolder::class).propertyLayouts.single().type.arguments[1].arguments.single()
        assertEquals(TypeKind.SoftReferenceType, nested.typeKind)
        assertEquals(TypeRefTarget.History(note.objectId), nested.target)
    }

    @Test
    fun retainsPropertyElementAndMapKeyHistoriesAcrossTargetRevisions() {
        val initial = ClassRegistry.build { referenceClasses(Links::class, Note::class) }
        val originalNoteId = initial.layoutFor(Note::class).id
        val history = StoredClassRegistry(initial.classes.map { layout ->
            val version = checkNotNull(layout.updatedVersion)
            if (layout.kClass == Note::class) {
                version.copy(layout = version.layout.copy(propertyLayouts = emptyList()))
            } else {
                version
            }
        })

        val restored = ClassRegistry.fromStored(history) { referenceClasses(Links::class, Note::class) }
        val finalNoteId = restored.layoutFor(Note::class).id
        val links = restored.layoutFor(Links::class)
        assertNotEquals(originalNoteId, finalNoteId)
        assertEquals(initial.layoutFor(Links::class).id, links.id)
        assertEquals(null, links.updatedVersion)
        val note = TypeRefTarget.History(originalNoteId.objectId)
        val properties = links.propertyLayouts.associateBy { it.prop.name }
        assertEquals(note, properties.getValue("direct").type.target)
        assertEquals(note, properties.getValue("list").type.arguments.single().target)
        assertEquals(listOf(note, note), properties.getValue("map").type.arguments.map { it.target })
    }

    @Test
    fun rejectsTruncatedRegistryMetadataOnReopen() {
        val committed = mutableMapOf<VersionId, StoredObject>()
        val metadata = mutableMapOf<VersionId, StoredObject>()
        val heads = mutableMapOf<String, VersionId>()
        val id = MemoryStore(committed, metadata, heads).use { store ->
            val objects = store.objectStore { referenceClass(Note::class) }
            objects.session().use {
                it.put(Note("metadata", false))
                it.commit()
            }
            objects.classRegistry.layoutFor(Note::class).id
        }
        metadata[id] = metadata.getValue(id).copy(bytes = byteArrayOf())

        MemoryStore(committed, metadata, heads).use { store ->
            assertFailsWith<BufferUnderflowException> { store.objectStore() }
        }
    }

    @Test
    fun restoresRegistryLayoutsAndIdsAfterReopeningTheStore() {
        val committed = mutableMapOf<VersionId, StoredObject>()
        val metadata = mutableMapOf<VersionId, StoredObject>()
        val heads = mutableMapOf<String, VersionId>()
        val random = Random(42)
        val notes = List(4) { Note("note-${random.nextInt()}", random.nextBoolean()) }
        val readings = List(4) { Reading(random.nextInt(), random.nextDouble()) }
        val (originalLayouts, noteIds, readingIds) = MemoryStore(committed, metadata, heads).use { store ->
            val server = store.objectStore { registerTestClasses() }
            val layouts = server.classRegistry.layoutSignatures()
            server.session().use { session ->
                val noteIds = notes.map { session.put(it) }
                val readingIds = readings.map { session.put(it) }
                session.commit()
                Triple(layouts, noteIds, readingIds)
            }
        }

        MemoryStore(committed, metadata, heads).use { store ->
            val server = store.objectStore { registerTestClasses() }
            assertEquals(originalLayouts, server.classRegistry.layoutSignatures())
            server.session().use { session ->
                assertEquals(notes, noteIds.map { session.get(it, Note::class) })
                assertEquals(readings, readingIds.map { session.get(it, Reading::class) })
            }
        }
    }

    private fun ClassRegistryBuilder.registerTestClasses() {
        referenceClasses(Note::class, Reading::class)
    }

    private fun ClassRegistry.layoutSignatures() = classes.filter { it.kClass == Note::class || it.kClass == Reading::class }.associate { layout ->
        layout.kClass to LayoutSignature(
            layout.id,
            layout.kind,
            layout.payloadEncoding,
            layout.propertyLayouts.map { it.toStoreVersion() },
        )
    }

    private data class LayoutSignature(
        val id: VersionId,
        val kind: TypeKind,
        val payloadEncoding: PayloadEncoding,
        val properties: List<StoredPropertyLayout>,
    )

    data class Note(val title: String, val pinned: Boolean)
    data class Reading(val sensor: Int, val value: Double)
    data class Links(val direct: Note, val list: ArrayList<Note>, val map: HashMap<Note, Note>)
    data class GenericHolder(val value: TripleBox<String, ArrayList<Note?>, Boolean>)
    data class TripleBox<A, B, C>(val first: A, val second: ArrayList<B?>, val third: C)
}
