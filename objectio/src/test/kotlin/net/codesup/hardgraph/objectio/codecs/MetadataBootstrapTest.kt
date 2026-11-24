package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.meta.ClassRegistry
import net.codesup.hardgraph.objectio.meta.ClassRegistryBuilder
import net.codesup.hardgraph.objectio.meta.StoredClassRegistry
import net.codesup.hardgraph.objectio.meta.StoredPropertyLayout
import net.codesup.hardgraph.objectio.meta.TypeKind
import net.codesup.hardgraph.objectio.store.StoredObject
import net.codesup.hardgraph.objectio.store.objectStore
import java.nio.BufferUnderflowException
import java.util.UUID
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals

class MetadataBootstrapTest {
    @Test
    fun resolvesPropertyElementAndMapKeyRefsToTheNewVersionId() {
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
        assertNotEquals(initial.layoutFor(Links::class).id, links.id)
        assertEquals(links.id, links.updatedVersion?.id)
        val properties = links.propertyLayouts.associateBy { it.prop.name }
        assertEquals(finalNoteId, properties.getValue("direct").typeRef.typeId)
        assertEquals(finalNoteId, properties.getValue("list").elementTypeRef?.typeId)
        assertEquals(finalNoteId, properties.getValue("map").elementTypeRef?.typeId)
        assertEquals(finalNoteId, properties.getValue("map").mapKeyTypeRef?.typeId)
    }

    @Test
    fun rejectsTruncatedRegistryMetadataOnReopen() {
        val committed = mutableMapOf<UUID, StoredObject>()
        val metadata = mutableMapOf<UUID, StoredObject>()
        MemoryStore(committed, metadata).use { store ->
            store.objectStore { referenceClass(Note::class) }.session().use {
                it.put(Note("metadata", false))
                it.commit()
            }
        }
        val (id, record) = metadata.entries.single()
        metadata[id] = record.copy(bytes = byteArrayOf())

        MemoryStore(committed, metadata).use { store ->
            assertFailsWith<BufferUnderflowException> { store.objectStore() }
        }
    }

    @Test
    fun restoresRegistryLayoutsAndIdsAfterReopeningTheStore() {
        val committed = mutableMapOf<UUID, StoredObject>()
        val metadata = mutableMapOf<UUID, StoredObject>()
        val random = Random(42)
        val notes = List(4) { Note("note-${random.nextInt()}", random.nextBoolean()) }
        val readings = List(4) { Reading(random.nextInt(), random.nextDouble()) }
        val (originalLayouts, noteIds, readingIds) = MemoryStore(committed, metadata).use { store ->
            val server = store.objectStore { registerTestClasses() }
            val layouts = server.classRegistry.layoutSignatures()
            server.session().use { session ->
                val noteIds = notes.map { session.put(it) }
                val readingIds = readings.map { session.put(it) }
                session.commit()
                Triple(layouts, noteIds, readingIds)
            }
        }

        MemoryStore(committed, metadata).use { store ->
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
            layout.isSequence,
            layout.propertyLayouts.map { it.toStoreVersion() },
        )
    }

    private data class LayoutSignature(
        val id: UUID,
        val kind: TypeKind,
        val isSequence: Boolean,
        val properties: List<StoredPropertyLayout>,
    )

    data class Note(val title: String, val pinned: Boolean)
    data class Reading(val sensor: Int, val value: Double)
    data class Links(val direct: Note, val list: ArrayList<Note>, val map: HashMap<Note, Note>)
}
