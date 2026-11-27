/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.store

import java.nio.file.Path
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import net.codesup.hardgraph.objectio.codecs.ClassValueCodec
import net.codesup.hardgraph.objectio.codecs.CodecFactory
import net.codesup.hardgraph.objectio.codecs.CodecRegistryBuilder
import net.codesup.hardgraph.objectio.codecs.impl.DefaultClassValueCodecFactory
import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.TypeKind
import net.codesup.hardgraph.objectio.meta.TypeRef
import net.codesup.hardgraph.objectio.meta.TypeRefTarget
import net.codesup.hardgraph.objectio.store.StorePartition
import net.codesup.hardgraph.objectio.store.StoredType
import net.codesup.hardgraph.objectio.store.VersionId
import net.codesup.hardgraph.objectio.store.objectStore
import net.codesup.hardgraph.objectio.store.readSchema
import net.codesup.hardgraph.store.MVStoreByteStoreTest.ReceiptBox
import net.codesup.hardgraph.store.MVStoreByteStoreTest.ReceiptLinks
import net.codesup.hardgraph.store.MVStoreByteStoreTest.VersionedEnvelope
import net.codesup.hardgraph.store.MVStoreByteStoreTest.VersionedReceipt
import org.junit.jupiter.api.io.TempDir

/** Checks historical layout retention and decoding across revisions of related classes. */
class LayoutEvolutionTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun publishedHistoricalLayoutSurvivesDeletionAndReplacementAttempts() {
        val file = directory.resolve("retained-layout.mv")
        val first = VersionedReceipt(42)
        val second = VersionedReceipt(43, "new")
        val firstId = MVStoreByteStore(file).use { bytes ->
            bytes.objectStore { registerOriginalReceiptLayout() }.session().use { session ->
                session.put(first).also { session.commit() }
            }
        }
        val secondId = MVStoreByteStore(file).use { bytes ->
            bytes.objectStore { referenceClass<VersionedReceipt>() }.session().use { session ->
                session.put(second).also { session.commit() }
            }
        }
        MVStoreByteStore(file).use { bytes ->
            bytes.session().use { session ->
                val historical = session.load(firstId).type.typeId
                val current = session.load(secondId).type.typeId
                assertNotEquals(historical, current)
                for (layout in listOf(historical, current)) {
                    assertFailsWith<IllegalStateException> { session.delete(layout, StorePartition.Meta) }
                }
                val layout = session.load(historical, StorePartition.Meta)
                session.store(historical, layout.type, layout.bytes, StorePartition.Meta)
                assertFailsWith<IllegalStateException> {
                    session.store(historical, layout.type, byteArrayOf(), StorePartition.Meta)
                }
                // Dropping the last counted metadata edge must also preserve an unpinned descriptor.
                session.setPinned(historical, false, StorePartition.Meta)
                val parent = VersionId(UUID.randomUUID())
                session.insert(parent, StoredType(parent), byteArrayOf(), StorePartition.Meta, listOf(historical))
                assertEquals(listOf(parent), session.delete(parent, StorePartition.Meta))
                assertEquals(0L, session.load(historical, StorePartition.Meta).incomingReferences)
                assertEquals(current, session.schemaHead(historical.objectId))
                session.commit()
            }
        }
        MVStoreByteStore(file).use { bytes ->
            val history = bytes.readSchema().latest(VersionedReceipt::class.java.name)!!
            bytes.objectStore().session().use { session ->
                assertEquals(history.previousVersion?.id, session.storeSession.load(firstId).type.typeId)
                assertEquals(history.id, session.storeSession.load(secondId).type.typeId)
                assertEquals(first, session.get(firstId, VersionedReceipt::class))
                assertEquals(second, session.get(secondId, VersionedReceipt::class))
            }
        }
    }

    @Test
    fun decodesObjectsWrittenWithBothLayoutVersionsAfterReopen() {
        val file = directory.resolve("layout-versions.mv")
        val original = VersionedReceipt(42)
        val updated = VersionedReceipt(43, "second version")
        val (originalId, originalLayoutId) = MVStoreByteStore(file).use { store ->
            val server = store.objectStore { registerOriginalReceiptLayout() }
            val id = server.session().use { session -> session.put(original).also { session.commit() } }
            id to server.classRegistry.layoutFor(VersionedReceipt::class).id
        }

        val (updatedId, updatedLayoutId) = MVStoreByteStore(file).use { store ->
            val server = store.objectStore { referenceClass(VersionedReceipt::class) }
            val layoutId = server.classRegistry.layoutFor(VersionedReceipt::class).id
            assertEquals(originalLayoutId.objectId, layoutId.objectId)
            assertTrue(layoutId > originalLayoutId)
            val id = server.session().use { session -> session.put(updated).also { session.commit() } }
            id to layoutId
        }

        MVStoreByteStore(file).use { store ->
            val constructed = mutableListOf<VersionId>()
            val factory = DefaultClassValueCodecFactory<VersionedReceipt>()
            val server = store.objectStore {
                referenceClass(VersionedReceipt::class) {
                    setCodecFactory(object : CodecFactory<VersionedReceipt> by factory {
                        override fun createCodec(
                            codecRegistryBuilder: CodecRegistryBuilder,
                            classLayout: ClassLayout<VersionedReceipt>,
                        ): ClassValueCodec<VersionedReceipt> {
                            constructed.add(classLayout.id)
                            return factory.createCodec(codecRegistryBuilder, classLayout)
                        }
                    })
                }
            }
            val expected = mapOf(originalLayoutId to 1, updatedLayoutId to 1)
            assertEquals(expected, constructed.groupingBy { it }.eachCount())
            assertEquals(updatedLayoutId, server.classRegistry.layoutFor(VersionedReceipt::class).id)
            server.session().use { session ->
                assertEquals(originalLayoutId, session.storeSession.load(originalId).type.typeId)
                assertEquals(updatedLayoutId, session.storeSession.load(updatedId).type.typeId)
                assertEquals(original, session.get(originalId, VersionedReceipt::class))
                assertEquals(updated, session.get(updatedId, VersionedReceipt::class))
            }
            assertEquals(expected, constructed.groupingBy { it }.eachCount())
        }
    }

    @Test
    fun decodesBothGraphVersionsWhenAReferencedLayoutChanges() {
        val file = directory.resolve("referenced-layout-versions.mv")
        val original = VersionedEnvelope(VersionedReceipt(42))
        val updated = VersionedEnvelope(VersionedReceipt(43, "second version"))

        val (originalId, originalParentId, originalChildId) = MVStoreByteStore(file).use { store ->
            val server = store.objectStore {
                referenceClass(VersionedEnvelope::class)
                registerOriginalReceiptLayout()
            }
            val id = server.session().use { session -> session.put(original).also { session.commit() } }
            val registry = server.classRegistry
            Triple(id, registry.layoutFor(VersionedEnvelope::class).id, registry.layoutFor(VersionedReceipt::class).id)
        }

        val (updatedId, updatedParentId, updatedChildId) = MVStoreByteStore(file).use { store ->
            val server = store.objectStore()
            val registry = server.classRegistry
            val parentId = registry.layoutFor(VersionedEnvelope::class).id
            val childId = registry.layoutFor(VersionedReceipt::class).id
            assertEquals(originalParentId, parentId)
            assertEquals(originalChildId.objectId, childId.objectId)
            assertTrue(childId > originalChildId)
            val id = server.session().use { session -> session.put(updated).also { session.commit() } }
            Triple(id, parentId, childId)
        }

        MVStoreByteStore(file).use { store ->
            val server = store.objectStore()
            val registry = server.classRegistry
            assertEquals(updatedParentId, registry.layoutFor(VersionedEnvelope::class).id)
            assertEquals(updatedChildId, registry.layoutFor(VersionedReceipt::class).id)
            val receiptIdentity = registry.layoutFor(VersionedReceipt::class).identityManager
            server.session().use { session ->
                fun checkGraph(id: VersionId, parentId: VersionId, childId: VersionId, expected: VersionedEnvelope) {
                    val parent = registry.layoutFor(TypeRef<VersionedEnvelope>(parentId, false, TypeKind.ReferenceType))
                    assertEquals(TypeRefTarget.History(childId.objectId), parent.propertyLayouts.single().type.target)
                    assertEquals(parentId, session.storeSession.load(id).type.typeId)
                    val restored = session.get(id, VersionedEnvelope::class)
                    assertEquals(expected, restored)
                    val receiptId = receiptIdentity.obtainId(restored.receipt)
                    assertEquals(childId, session.storeSession.load(receiptId).type.typeId)
                }
                checkGraph(originalId, originalParentId, originalChildId, original)
                checkGraph(updatedId, updatedParentId, updatedChildId, updated)
            }
        }
    }

    @Test
    fun targetEvolutionPreservesReferenceDeclarationsAndReadsTheTargetRecordSchema() {
        val path = directory.resolve("reference-histories.mv")
        val before = VersionedReceipt(7)
        val after = VersionedReceipt(8, "updated")
        val (rootId, receiptId) = MVStoreByteStore(path).use { store ->
            val writer = store.objectStore {
                referenceClass<ReceiptLinks> { property(ReceiptLinks::soft) { softReference() } }
                registerOriginalReceiptLayout()
            }
            writer.session().use { session ->
                val receipt = session.put(before)
                val root = session.put(ReceiptLinks(ReceiptBox(before), before))
                session.commit()
                root to receipt
            }
        }
        val original = MVStoreByteStore(path).use { store ->
            val schema = store.readSchema()
            // Only the referring class is explicitly published. Its target still needs the new revision.
            store.objectStore(schema) { referenceClass<ReceiptLinks>() }.publishSchema()
            val previousTarget = requireNotNull(schema.latest(VersionedReceipt::class.java.name))
            assertEquals(previousTarget.id, store.readSchema().latest(VersionedReceipt::class.java.name)?.previousVersion?.id)
            store.objectStore().session().use { session ->
                session.put(receiptId.next(), after)
                session.commit()
            }
            schema
        }
        MVStoreByteStore(path).use { store ->
            val schema = store.readSchema()
            val oldTarget = requireNotNull(original.latest(VersionedReceipt::class.java.name))
            assertEquals(oldTarget.id, schema.latest(VersionedReceipt::class.java.name)?.previousVersion?.id)
            val root = requireNotNull(original.latest(ReceiptLinks::class.java.name))
            assertEquals(listOf(root), schema.history(root.id.objectId))
            val fields = root.layout.propertyLayouts.associateBy { it.name }
            val history = TypeRefTarget.History(oldTarget.id.objectId)
            assertEquals(history, fields.getValue("soft").declaredType.target)
            assertEquals(history, fields.getValue("hard").type.arguments.single().target)
            store.objectStore(schema).session().use { session ->
                assertEquals(ReceiptLinks(ReceiptBox(before), after), session.get(rootId, ReceiptLinks::class))
            }
        }
    }
}
