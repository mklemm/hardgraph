package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.meta.ClassRegistry
import net.codesup.hardgraph.objectio.meta.ClassRegistryBuilder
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

class MetadataBootstrapTest {
    @Test
    fun rejectsTruncatedRegistryMetadataOnReopen() {
        val committed = mutableMapOf<UUID, StoredObject>()
        MemoryStore(committed).use { store ->
            store.objectStore().session().use { it.commit() }
        }
        val (id, metadata) = committed.entries.single()
        committed[id] = metadata.copy(bytes = byteArrayOf())

        MemoryStore(committed).use { store ->
            assertFailsWith<BufferUnderflowException> { store.objectStore() }
        }
    }

    @Test
    fun restoresRegistryLayoutsAndIdsAfterReopeningTheStore() {
        val committed = mutableMapOf<UUID, StoredObject>()
        val random = Random(42)
        val notes = List(4) { Note("note-${random.nextInt()}", random.nextBoolean()) }
        val readings = List(4) { Reading(random.nextInt(), random.nextDouble()) }
        val (originalLayouts, noteIds, readingIds) = MemoryStore(committed).use { store ->
            val server = store.objectStore { registerTestClasses() }
            val layouts = server.classRegistry.layoutSignatures()
            server.session().use { session ->
                val noteIds = notes.map { session.put(it) }
                val readingIds = readings.map { session.put(it) }
                session.commit()
                Triple(layouts, noteIds, readingIds)
            }
        }

        MemoryStore(committed).use { store ->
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

    private fun ClassRegistry.layoutSignatures() = classes.associate { layout ->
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
}
