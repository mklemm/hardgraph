/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.mvstore

import java.nio.file.Path
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import net.codesup.hardgraph.core.codecs.impl.PrimitiveCodecs
import net.codesup.hardgraph.core.meta.TypeKind
import net.codesup.hardgraph.core.meta.TypeRefTarget
import net.codesup.hardgraph.core.meta.persistent.Content
import net.codesup.hardgraph.core.meta.persistent.InlineTypeTag
import net.codesup.hardgraph.core.meta.persistent.PayloadEncoding
import net.codesup.hardgraph.core.meta.persistent.StoredClassLayout
import net.codesup.hardgraph.core.meta.persistent.StoredClassLayoutStructure
import net.codesup.hardgraph.core.meta.persistent.StoredPropertyLayout
import net.codesup.hardgraph.core.meta.persistent.StoredTypeRef
import net.codesup.hardgraph.core.meta.persistent.readPayload
import net.codesup.hardgraph.core.store.ByteStore
import net.codesup.hardgraph.core.store.StorePartition
import net.codesup.hardgraph.core.store.StoredType
import net.codesup.hardgraph.core.store.VersionId
import net.codesup.hardgraph.core.store.objectStore
import net.codesup.hardgraph.core.store.readSchema
import net.codesup.hardgraph.mvstore.MVStoreByteStoreTest.IncompatibleReceipt
import net.codesup.hardgraph.mvstore.MVStoreByteStoreTest.Receipt
import net.codesup.hardgraph.mvstore.MVStoreByteStoreTest.Status
import net.codesup.hardgraph.mvstore.MVStoreByteStoreTest.StatusReport
import net.codesup.hardgraph.mvstore.MVStoreByteStoreTest.VersionedEnvelope
import net.codesup.hardgraph.mvstore.MVStoreByteStoreTest.VersionedReceipt
import org.junit.jupiter.api.io.TempDir

/** Verifies schema-only inspection, enum decoding and historical JVM bindings after reopening a store. */
class HistoricalLayoutBindingTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun inspectsLayoutHistoryWithoutLoadingEitherDomainClass() {
        val path = directory.resolve("schema-only.mv")
        val leaf = StoredClassLayout(
            VersionId(UUID.randomUUID()), StoredClassLayoutStructure("removed.Leaf", emptyList()), null,
        )
        val first = StoredClassLayout(
            VersionId(UUID.randomUUID()), StoredClassLayoutStructure("removed.Root", emptyList()), null,
        )
        val child = StoredPropertyLayout("child", StoredTypeRef(leaf.id, true, TypeKind.SoftReferenceType))
        val second = StoredClassLayout(first.id.next(), first.layout.copy(propertyLayouts = listOf(child)), first)
        MVStoreByteStore(path).use { bytes ->
            bytes.objectStore().session(StorePartition.Meta).use { meta ->
                meta.put(leaf)
                meta.put(second)
                meta.commit()
            }
        }
        val schema = MVStoreByteStore(path).use { it.readSchema() }
        assertEquals(setOf(leaf.id, first.id, second.id), schema.classLayouts.map { it.id }.toSet())
        assertEquals(listOf(first, second), schema.history(first.id.objectId))
        assertEquals(second, schema.latest("removed.Root"))
        assertEquals(child, schema.layout(second.id)?.layout?.propertyLayouts?.single())
    }

    @Test
    fun readsEnumMapAndSequencePayloadsFromTheReopenedSchema() {
        val path = directory.resolve("wire-schema.mv")
        val report = StatusReport(linkedMapOf("today" to arrayListOf(Status.Done, null, Status.Waiting)))
        val id = MVStoreByteStore(path).use { bytes ->
            bytes.objectStore { referenceClass<StatusReport>() }.session().use { session ->
                session.put(report).also { session.commit() }
            }
        }
        MVStoreByteStore(path).use { bytes ->
            val schema = bytes.readSchema()
            val status = requireNotNull(schema.latest(Status::class.java.name))
            assertEquals(PayloadEncoding.EnumByName(listOf("Done", "Waiting")), status.layout.payloadEncoding)
            assertEquals(InlineTypeTag.None, status.layout.inlineTypeTag)
            val map = requireNotNull(schema.latest(Map::class.java.name)).layout
            assertEquals(InlineTypeTag.RuntimeLayoutVersionId, map.inlineTypeTag)
            val root = assertIs<PayloadEncoding.Content>(map.payloadEncoding).root
            val entry = (root as Content.Repeat).item as Content.Group
            assertEquals(listOf(TypeRefTarget.Parameter(0), TypeRefTarget.Parameter(1)),
                entry.members.map { (it as Content.Slot).type.target })
            assertEquals(mapOf("groups" to listOf(listOf("today", listOf("Done", null, "Waiting")))),
                schema.readPayload(bytes.session().use { it.load(id) }))
            bytes.objectStore(schema).session().use { assertEquals(report, it.get(id, StatusReport::class)) }
        }
    }

    @Test
    fun readsRemovedEnumSymbolsUsingTheExactHistoricalLayout() {
        val path = directory.resolve("removed-enum.mv")
        val first = StoredClassLayout(VersionId(UUID.randomUUID()), StoredClassLayoutStructure(
            "removed.Status", emptyList(), TypeKind.ValueType, PayloadEncoding.EnumByName(listOf("Sent")),
        ), null)
        val second = StoredClassLayout(first.id.next(), first.layout.copy(
            payloadEncoding = PayloadEncoding.EnumByName(listOf("Done")),
        ), first)
        val id = VersionId(UUID.randomUUID())
        MVStoreByteStore(path).use { bytes ->
            bytes.objectStore().session(StorePartition.Meta).use { session ->
                session.put(second)
                session.commit()
            }
            bytes.session().use { session ->
                session.store(id, StoredType(first.id), byteArrayOf(0, 0, 0, 4) + "Sent".encodeToByteArray())
                session.commit()
            }
        }
        MVStoreByteStore(path).use { bytes ->
            val schema = bytes.readSchema()
            val record = bytes.session().use { it.load(id) }
            assertEquals("Sent", schema.readPayload(record))
            val invalid = record.copy(type = StoredType(second.id))
            assertContains(assertFailsWith<IllegalArgumentException> { schema.readPayload(invalid) }.message.orEmpty(), "Sent")
        }
    }

    @Test
    fun customEnumCodecVersionsAreDistinctFromTheEnumNameEncoding() {
        val path = directory.resolve("enum-codec.mv")
        fun ByteStore.write(version: UInt) = objectStore {
            simpleValueClasses {
                codec<Status>({ putInt(it.ordinal) }, { Status.entries[getInt()] }, "test.status", version)
            }
        }.session().use { session -> session.put(Status.Done).also { session.commit() } }

        MVStoreByteStore(path).use { bytes ->
            val first = bytes.write(1u)
            val second = bytes.write(2u)
            val schema = bytes.readSchema()
            val old = bytes.session().use { it.load(first) }
            val current = bytes.session().use { it.load(second) }
            assertEquals(old.type.typeId.objectId, current.type.typeId.objectId)
            assertTrue(current.type.typeId > old.type.typeId)
            val format = PayloadEncoding.Codec("test.status", 1u)
            assertEquals(format, schema.layout(old.type.typeId)?.layout?.payloadEncoding)
            assertEquals(format.copy(formatVersion = 2u), schema.layout(current.type.typeId)?.layout?.payloadEncoding)
            assertContains(assertFailsWith<IllegalArgumentException> { schema.readPayload(old) }.message.orEmpty(), "test.status")
            assertEquals(1, schema.readPayload(old, mapOf(format to { getInt() })))
        }
    }

    @Test
    fun bindsOnlyTheGraphBeingReadWithoutDerivingANewWriteLayout() {
        val path = directory.resolve("partial-schema.mv")
        val missingType = VersionId(UUID.randomUUID())
        val missingId = VersionId(UUID.randomUUID())
        val graph = VersionedEnvelope(VersionedReceipt(42))
        val graphId = MVStoreByteStore(path).use { bytes ->
            val objects = bytes.objectStore {
                referenceClass<VersionedEnvelope>()
                registerOriginalReceiptLayout()
            }
            objects.session(StorePartition.Meta).use { meta ->
                meta.put(StoredClassLayout(missingType, StoredClassLayoutStructure("removed.Invoice", emptyList()), null))
                meta.commit()
            }
            bytes.session().use {
                it.store(missingId, StoredType(missingType), byteArrayOf())
                it.commit()
            }
            objects.session().use { session -> session.put(graph).also { session.commit() } }
        }
        MVStoreByteStore(path).use { bytes ->
            val schema = bytes.readSchema()
            // The current receipt class has an extra defaulted field. Its stored layout has only "number".
            val receipt = requireNotNull(schema.latest(VersionedReceipt::class.java.name))
            assertEquals(listOf("number"), receipt.layout.propertyLayouts.map { it.name })
            val objects = bytes.objectStore(schema)
            objects.session().use { session ->
                assertEquals(graph, session.get(graphId, VersionedEnvelope::class))
                val failure = assertFailsWith<IllegalArgumentException> { session.get(missingId, Any::class) }
                assertContains(failure.message.orEmpty(), "removed.Invoice")
                assertContains(failure.message.orEmpty(), missingType.toString())
                session.commit()
            }
            assertFalse(objects.classRegistry.classes.any { it.kClass == VersionedReceipt::class })
            assertEquals(schema.classLayouts.toSet(), bytes.readSchema().classLayouts.toSet())

            val writer = bytes.objectStore(schema) { referenceClass<VersionedReceipt>() }
            writer.session().use { session ->
                session.put(VersionedReceipt(43, "added field"))
                session.commit()
            }
            assertEquals(receipt.id, bytes.readSchema().latest(VersionedReceipt::class.java.name)?.previousVersion?.id)
            assertEquals(receipt.id, schema.latest(VersionedReceipt::class.java.name)?.id)
        }
    }

    @Test
    fun migratesAnObjectWhenItsOriginalClassIsUnavailable() {
        val file = directory.resolve("historic-name.mv")
        val oldName = "example.removed.Receipt"
        val oldType = VersionId(UUID.randomUUID())
        val originalId = VersionId(UUID.randomUUID())
        val migratedId = originalId.next()
        val number = StoredPropertyLayout("number", StoredTypeRef(
            requireNotNull(PrimitiveCodecs.idFor(Int::class)), false, TypeKind.Primitive,
        ))
        val layout = StoredClassLayout(oldType, StoredClassLayoutStructure(oldName, listOf(number)), null)
        MVStoreByteStore(file).use { store ->
            // The historical domain class is absent from this JVM.
            store.objectStore().session(StorePartition.Meta).use { meta ->
                meta.put(layout)
                meta.commit()
            }
            store.session().use { session ->
                session.store(originalId, StoredType(oldType), byteArrayOf(0, 0, 0, 42))
                session.commit()
            }
        }
        fun open(store: ByteStore) = store.objectStore {
            referenceClass<Receipt> { historicName(oldName, versions = 0u..0u) }
            referenceClass<VersionedReceipt>()
        }
        MVStoreByteStore(file).use { store ->
            val objects = open(store)
            assertEquals(setOf(oldType), storedLayoutIds(store))
            objects.session().use { session ->
                val old = session.get(originalId, Receipt::class)
                assertEquals(Receipt(42), old)
                assertFailsWith<IllegalArgumentException> { session.put(old) }
                session.put(migratedId, VersionedReceipt(old.number, "migrated"))
                session.commit()
            }
        }
        MVStoreByteStore(file).use { store ->
            open(store).session().use { session ->
                assertEquals(Receipt(42), session.get(originalId, Receipt::class))
                assertEquals(VersionedReceipt(42, "migrated"), session.get(migratedId, VersionedReceipt::class))
            }
            store.objectStore { referenceClass<Receipt> { historicName(oldName) } }
            val conflict = assertFailsWith<IllegalArgumentException> {
                store.objectStore {
                    referenceClass<Receipt> { historicName(oldName) }
                    referenceClass<VersionedReceipt> { historicName(oldName) }
                }
            }
            assertContains(conflict.message.orEmpty(), oldType.toString())
            assertContains(conflict.message.orEmpty(), Receipt::class.java.name)
            assertContains(conflict.message.orEmpty(), VersionedReceipt::class.java.name)
            assertFailsWith<IllegalArgumentException> {
                store.objectStore { referenceClass<IncompatibleReceipt> { historicName(oldName) } }
            }
        }
    }

    private val formerReceiptName = "example.removed.VersionedReceipt"

    private fun seedReceiptHistory(path: Path): List<VersionId> {
        val number = StoredPropertyLayout("number", StoredTypeRef(
            requireNotNull(PrimitiveCodecs.idFor(Int::class)), false, TypeKind.Primitive,
        ))
        val note = StoredPropertyLayout("note", StoredTypeRef(
            requireNotNull(PrimitiveCodecs.idFor(String::class)), false, TypeKind.Primitive,
        ))
        val first = StoredClassLayout(VersionId(UUID.randomUUID()), StoredClassLayoutStructure(formerReceiptName, listOf(number)), null)
        val second = StoredClassLayout(first.id.next(), first.layout.copy(propertyLayouts = listOf(number, note)), first)
        // Revision 2 adds a declared default without changing the two payload fields.
        val third = StoredClassLayout(second.id.next(), second.layout.copy(
            propertyLayouts = listOf(number, note.copy(hasDeclaredDefault = true)),
        ), second)
        return MVStoreByteStore(path).use { store ->
            store.objectStore().session(StorePartition.Meta).use { session ->
                session.put(third)
                session.commit()
            }
            val id = VersionId(UUID.randomUUID())
            val secondId = id.next()
            val thirdId = secondId.next()
            store.session().use { session ->
                session.store(id, StoredType(first.id), byteArrayOf(0, 0, 0, 1))
                // Stored order is number then note, independent of reflected property order.
                session.store(secondId, StoredType(second.id), byteArrayOf(0, 0, 0, 2, 0, 0, 0, 1, 65))
                session.store(thirdId, StoredType(third.id), byteArrayOf(0, 0, 0, 3, 0, 0, 0, 1, 66))
                session.commit()
            }
            listOf(id, secondId, thirdId)
        }
    }

    @Test
    fun selectsDifferentReadBindingsForTwoLayoutVersions() {
        val path = directory.resolve("historic-ranges.mv")
        val (id, secondId) = seedReceiptHistory(path)
        val name = formerReceiptName
        MVStoreByteStore(path).use { store ->
            assertFailsWith<IllegalArgumentException> {
                store.objectStore { referenceClass<Receipt> { historicName(name) } }
            }
            store.objectStore {
                referenceClass<Receipt> { historicName(name, 0u..0u) }
                referenceClass<VersionedReceipt> { historicName(name, 1u..1u) }
            }.session().use { session ->
                assertEquals(Receipt(1), session.get(id, Receipt::class))
                assertEquals(VersionedReceipt(2, "A"), session.get(secondId, VersionedReceipt::class))
            }
        }
    }

    @Test
    fun readsLaterRevisionsThroughAWritableAliasAlongsideAMigrationBinding() {
        val path = directory.resolve("mixed-alias-ranges.mv")
        val (first, second, third) = seedReceiptHistory(path)
        fun open(bytes: ByteStore, currentRange: UIntRange) = bytes.objectStore {
            referenceClass<VersionedReceipt> { readAlias(formerReceiptName, versions = currentRange) }
            referenceClass<Receipt> { historicName(formerReceiptName, versions = 0u..0u) }
        }
        val later = 1u..UInt.MAX_VALUE
        val current = MVStoreByteStore(path).use { bytes ->
            val overlap = assertFailsWith<IllegalArgumentException> { open(bytes, 0u..1u) }
            assertContains(overlap.message.orEmpty(), "claimed by")
            open(bytes, later).session().use { session ->
                assertEquals(Receipt(1), session.get(first, Receipt::class))
                assertEquals(VersionedReceipt(2, "A"), session.get(second, VersionedReceipt::class))
                assertEquals(VersionedReceipt(3, "B"), session.get(third, VersionedReceipt::class))
                session.put(VersionedReceipt(4, "current")).also { session.commit() }
            }
        }
        MVStoreByteStore(path).use { bytes ->
            open(bytes, later).session().use { session ->
                assertEquals(Receipt(1), session.get(first, Receipt::class))
                assertEquals(VersionedReceipt(3, "B"), session.get(third, VersionedReceipt::class))
                assertEquals(VersionedReceipt(4, "current"), session.get(current, VersionedReceipt::class))
            }
        }
    }
}
