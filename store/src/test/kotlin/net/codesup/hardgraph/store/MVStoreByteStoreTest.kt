/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.store

import net.codesup.hardgraph.objectio.meta.persistent.Content
import net.codesup.hardgraph.objectio.store.SchemaPublicationMode.Explicit
import net.codesup.hardgraph.objectio.store.VersionId
import net.codesup.hardgraph.objectio.codecs.testClasses
import net.codesup.hardgraph.objectio.codecs.ObjectBuilderFactory
import net.codesup.hardgraph.objectio.codecs.CodecFactory
import net.codesup.hardgraph.objectio.codecs.CodecRegistryBuilder
import net.codesup.hardgraph.objectio.codecs.ClassValueCodec
import net.codesup.hardgraph.objectio.codecs.impl.DefaultClassValueCodecFactory
import net.codesup.hardgraph.objectio.codecs.impl.PrimitiveCodecs
import net.codesup.hardgraph.objectio.codecs.impl.ValueConstructorObjectBuilderStrategy
import net.codesup.hardgraph.objectio.meta.ClassRegistryBuilder
import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.persistent.InlineTypeTag
import net.codesup.hardgraph.objectio.meta.persistent.PayloadEncoding
import net.codesup.hardgraph.objectio.meta.TypeRefTarget
import net.codesup.hardgraph.objectio.meta.persistent.readPayload
import net.codesup.hardgraph.objectio.meta.persistent.StoredClassLayout
import net.codesup.hardgraph.objectio.meta.persistent.StoredClassLayoutStructure
import net.codesup.hardgraph.objectio.meta.persistent.StoredPropertyLayout
import net.codesup.hardgraph.objectio.meta.TypeKind
import net.codesup.hardgraph.objectio.meta.TypeRef
import net.codesup.hardgraph.objectio.store.ByteStore
import net.codesup.hardgraph.objectio.store.ByteStoreSession
import net.codesup.hardgraph.objectio.store.StorePartition
import net.codesup.hardgraph.objectio.store.StoredObject
import net.codesup.hardgraph.objectio.meta.persistent.fixedClassRegistryVersionId
import net.codesup.hardgraph.objectio.store.readSchema
import net.codesup.hardgraph.objectio.store.objectStore
import net.codesup.hardgraph.objectio.store.StoredType
import net.codesup.hardgraph.objectio.meta.persistent.StoredTypeRef
import org.h2.mvstore.MVStore
import org.h2.mvstore.tx.TransactionStore
import org.h2.mvstore.type.ByteArrayDataType
import org.junit.jupiter.api.io.TempDir
import jdk.jfr.Recording
import jdk.jfr.consumer.RecordingFile
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Exercises MVStore transactions, revision identity, graph reads, and schema publication through
 * the storage and session APIs.
 */
class MVStoreByteStoreTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun forceOnCommitDefaultsToEnabledAndCanChangeOnReopen() {
        val file = directory.resolve("commit-policy.mv")
        val type = StoredType(VersionId(UUID.randomUUID()))
        val committed = mutableListOf<VersionId>()
        val discarded = VersionId(UUID.randomUUID())
        for (force in listOf(true, false)) {
            val store = if (force) MVStoreByteStore(file) else MVStoreByteStore(file, forceOnCommit = false)
            store.use { bytes ->
                val events = directory.resolve("force-$force.jfr")
                Recording().use { recording ->
                    recording.enable("jdk.FileForce").withoutThreshold().withoutStackTrace()
                    recording.start()
                    val id = VersionId(UUID.randomUUID())
                    bytes.session().use { writer ->
                        writer.store(id, type, byteArrayOf(7))
                        writer.commit()
                    }
                    bytes.session().use { writer ->
                        writer.store(discarded, type, byteArrayOf(8))
                        writer.rollback()
                    }
                    recording.stop()
                    recording.dump(events)
                    committed.add(id)
                }
                val forces = RecordingFile.readAllEvents(events).count {
                    it.eventType.name == "jdk.FileForce" && Files.isSameFile(file, Path.of(it.getString("path")))
                }
                assertEquals(if (force) 1 else 0, forces)
            }
        }
        MVStoreByteStore(file).use { bytes ->
            bytes.session().use { reader ->
                committed.forEach { assertContentEquals(byteArrayOf(7), reader.load(it).bytes) }
                assertEquals(null, reader.probeType(discarded))
            }
        }
    }

    @Test
    fun reopensAndWritesWithDifferentPageSplitTargets() {
        val file = directory.resolve("page-target.mv")
        assertFailsWith<IllegalArgumentException> { MVStoreByteStore(file, pageSplitSizeBytes = 0) }
        assertFalse(java.nio.file.Files.exists(file))

        val type = StoredType(VersionId(UUID.randomUUID()))
        val ids = List(128) { VersionId(UUID.randomUUID()) }
        fun payload(index: Int) = ByteArray(1024) { (it + index).toByte() }
        MVStoreByteStore(file, pageSplitSizeBytes = 4096).use { bytes ->
            bytes.session().use { session ->
                ids.forEachIndexed { index, id -> session.store(id, type, payload(index)) }
                session.commit()
            }
        }
        val additional = VersionId(UUID.randomUUID())
        MVStoreByteStore(file).use { bytes ->
            bytes.session().use { session ->
                ids.forEachIndexed { index, id -> assertContentEquals(payload(index), session.load(id).bytes) }
                session.store(additional, type, payload(ids.size))
                session.commit()
            }
        }
        MVStoreByteStore(file, pageSplitSizeBytes = 4096).use { bytes ->
            bytes.session().use { assertContentEquals(payload(ids.size), it.load(additional).bytes) }
        }
    }

    private fun storedLayoutIds(store: ByteStore): Set<VersionId> =
        store.session().use { session ->
            session.loadAll(StoredType(fixedClassRegistryVersionId), StorePartition.Meta)
                .map { it.first }.toSet()
        }

    @Test
    fun explicitlyPublishesUnusedLayoutsAndTheirDependenciesAcrossReopen() {
        val path = directory.resolve("published-schema.mv")
        fun model(builder: ClassRegistryBuilder) = with(builder) {
            referenceClass<VersionedEnvelope>()
            valueClass<Status>()
            valueClass<java.time.LocalDate>()
        }
        val published = MVStoreByteStore(path).use { bytes ->
            val objects = bytes.objectStore { model(this) }
            assertTrue(bytes.readSchema().classLayouts.isEmpty())
            objects.publishSchema()
            val schema = bytes.readSchema()
            val names = schema.classLayouts.map { it.layout.className }.toSet()
            for (type in listOf(VersionedEnvelope::class, VersionedReceipt::class, Status::class, java.time.LocalDate::class,
                Enum::class, Comparable::class, Any::class)) assertContains(names, type.java.name)
            assertFalse(Message::class.java.name in names)
            objects.publishSchema()
            schema.classLayouts.toSet()
        }
        MVStoreByteStore(path).use { bytes ->
            assertEquals(published, bytes.readSchema().classLayouts.toSet())
            bytes.objectStore(bytes.readSchema()) { model(this) }.publishSchema()
            assertEquals(published, bytes.readSchema().classLayouts.toSet())
            assertTrue(bytes.session().use { it.queryBytes(StorePartition.Objects) { _, _, _ -> true } }.isEmpty())
        }
    }

    @Test
    fun explicitWritesRequireCommittedLayoutsAndReuseThemAfterReopen() {
        val path = directory.resolve("explicit-publication.mv")
        val first = MVStoreByteStore(path).use { bytes ->
            val store = bytes.objectStore(Explicit) { referenceClass<Receipt>() }
            store.session().use { session ->
                val failure = assertFailsWith<IllegalStateException> { session.put(Receipt(0)) }
                assertContains(failure.message.orEmpty(), "publishSchema()")
                assertFailsWith<IllegalStateException> { session.commit() }
            }
            assertTrue(bytes.readSchema().classLayouts.isEmpty())
            store.publishSchema()
            store.session().use { session -> session.put(Receipt(1)).also { session.commit() } }
        }
        MVStoreByteStore(path).use { bytes ->
            val store = bytes.objectStore(bytes.readSchema(), Explicit) {
                referenceClass<Receipt>()
                referenceClass<Message>()
            }
            store.session().use { session ->
                assertEquals(Receipt(1), session.get(first, Receipt::class))
                val discarded = session.put(Receipt(2))
                assertFailsWith<IllegalStateException> { session.put(Message("unpublished")) }
                assertFailsWith<IllegalStateException> { session.commit() }
                assertEquals(null, bytes.session().use { it.probeType(discarded) })
            }
            store.publishSchema()
            store.session().use { session ->
                session.put(Message("published"))
                session.commit()
            }
        }
    }

    data class ReceiptList(val receipts: List<Receipt>)

    @Test
    fun bootstrapPublishesRuntimeArrayListForADeclaredListWithoutApplicationRegistration() {
        val path = directory.resolve("explicit-inline.mv")
        val graph = ReceiptList(arrayListOf(Receipt(3)))
        val id = MVStoreByteStore(path).use { bytes ->
            val store = bytes.objectStore(Explicit) { referenceClass<ReceiptList>() }
            store.publishSchema()
            assertEquals(store.classRegistry.layoutFor(ArrayList::class).id,
                bytes.readSchema().latest(ArrayList::class.java.name)?.id)
            store.session().use { session -> session.put(graph).also { session.commit() } }
        }
        MVStoreByteStore(path).use { bytes ->
            val reopened = bytes.objectStore(Explicit) { referenceClass<ReceiptList>() }
            reopened.session().use { session ->
                assertEquals(graph, session.get(id, ReceiptList::class))
                session.put(ReceiptList(arrayListOf(Receipt(4))))
                session.commit()
            }
        }
    }

    interface Detail
    data class TextDetail(val text: String) : Detail
    data class DetailedReceipt(val detail: Detail)

    @Test
    fun putRejectsAnUnpublishedApplicationSubtypeInAPublishedGraph() {
        MVStoreByteStore(directory.resolve("explicit-polymorphic.mv")).use { bytes ->
            bytes.objectStore(Explicit) { referenceClass<DetailedReceipt>() }.publishSchema()
            val store = bytes.objectStore(Explicit) {
                referenceClass<DetailedReceipt>()
                referenceClass<TextDetail>()
            }
            val graph = DetailedReceipt(TextDetail("nested"))
            store.session().use { session ->
                val failure = assertFailsWith<IllegalStateException> { session.put(graph) }
                assertContains(failure.message.orEmpty(), "TextDetail")
                assertFailsWith<IllegalStateException> { session.commit() }
            }
            assertEquals(null, bytes.readSchema().latest(TextDetail::class.java.name))
            store.publishSchema()
            val id = store.session().use { session -> session.put(graph).also { session.commit() } }
            store.session().use { assertEquals(graph, it.get(id, DetailedReceipt::class)) }
        }
    }

    @Test
    fun failedExplicitPublicationCannotAuthorizeWrites() {
        MVStoreByteStore(directory.resolve("explicit-failed-publication.mv")).use { bytes ->
            var failCommit = true
            val observed = object : ByteStore by bytes {
                override fun session(): ByteStoreSession {
                    val tx = bytes.session()
                    return object : ByteStoreSession by tx {
                        override fun commit() {
                            check(!failCommit) { "Injected publication failure" }
                            tx.commit()
                        }
                    }
                }
            }
            val store = observed.objectStore(Explicit) { referenceClass<Receipt>() }
            assertFailsWith<IllegalStateException> { store.publishSchema() }
            assertTrue(bytes.readSchema().classLayouts.isEmpty())
            failCommit = false
            store.session().use { session ->
                assertFailsWith<IllegalStateException> { session.put(Receipt(1)) }
                assertFailsWith<IllegalStateException> { session.commit() }
            }
            store.publishSchema()
            store.session().use { session ->
                session.put(Receipt(2))
                session.commit()
            }
        }
    }

    @Test
    fun explicitCommitChecksTransitiveHeadsEvenWhenTheDependencyIsAbsentFromThePayload() {
        MVStoreByteStore(directory.resolve("explicit-stale.mv")).use { bytes ->
            // Interleave the publisher after typed-session preparation, just before the physical commit.
            var beforeCommit: () -> Unit = {}
            val observed = object : ByteStore by bytes {
                override fun session(): ByteStoreSession {
                    val tx = bytes.session()
                    return object : ByteStoreSession by tx {
                        override fun commit() {
                            beforeCommit()
                            tx.commit()
                        }
                    }
                }
            }
            val old = observed.objectStore(Explicit) {
                registerOriginalReceiptLayout()
                referenceClass<OptionalReceipt>()
            }
            old.publishSchema()
            old.session().use { stale ->
                val id = stale.put(OptionalReceipt(null))
                val newer = bytes.objectStore { referenceClass<VersionedReceipt>() }
                beforeCommit = newer::publishSchema
                val failure = assertFailsWith<IllegalStateException> { stale.commit() }
                assertContains(failure.message.orEmpty(), VersionedReceipt::class.java.name)
                assertEquals(null, bytes.session().use { it.probeType(id) })
            }
        }
    }

    @Test
    fun emptyTypedRootStillRequiresItsTypeArgumentToBePublished() {
        MVStoreByteStore(directory.resolve("explicit-argument.mv")).use { bytes ->
            bytes.objectStore(Explicit).publishSchema()
            val store = bytes.objectStore(Explicit) {
                referenceClass<Receipt>()
            }
            val list = store.classRegistry.layoutFor(ArrayList::class)
            val receipt = store.classRegistry.layoutFor(Receipt::class)
            val type = TypeRef<ArrayList<Receipt>>(list.id, false, list.kind,
                listOf(TypeRef<Receipt>(receipt.id, false, receipt.kind)))
            store.session().use { session ->
                val failure = assertFailsWith<IllegalStateException> { session.put(arrayListOf(), type) }
                assertContains(failure.message.orEmpty(), "Receipt")
                assertFailsWith<IllegalStateException> { session.commit() }
            }
            store.publishSchema()
            store.session().use { session ->
                session.put(arrayListOf(), type)
                session.commit()
            }
        }
    }

    data class OptionalReceipt(val receipt: VersionedReceipt?)

    @Test
    fun publicationAdvancesChangedLayoutsAndRollsBackAConflictingModel() {
        MVStoreByteStore(directory.resolve("publish-evolution.mv")).use { bytes ->
            val first = bytes.objectStore { registerOriginalReceiptLayout() }
            val competing = bytes.objectStore {
                referenceClass<Message>()
                referenceClass<VersionedReceipt>()
            }
            first.publishSchema()
            val before = bytes.readSchema()
            assertFailsWith<IllegalStateException> { competing.publishSchema() }
            assertEquals(before.classLayouts.toSet(), bytes.readSchema().classLayouts.toSet())
            val previous = requireNotNull(before.latest(VersionedReceipt::class.java.name))
            bytes.objectStore(before) { referenceClass<VersionedReceipt>() }.publishSchema()
            val history = bytes.readSchema().history(previous.id.objectId)
            assertEquals(2, history.size)
            assertEquals(previous.id, history.first().id)
            assertEquals(previous, history.last().previousVersion)
        }
    }

    @Test
    fun competingPublishersCannotAdvanceTheSamePredecessor() {
        val path = directory.resolve("competing-heads.mv")
        val name = VersionedReceipt::class.java.name
        val (winner, loser) = MVStoreByteStore(path).use { bytes ->
            bytes.objectStore { registerOriginalReceiptLayout() }.publishSchema()
            val snapshot = bytes.readSchema()
            val parent = requireNotNull(snapshot.latest(name))
            val publishers = List(2) { bytes.objectStore(snapshot) { referenceClass<VersionedReceipt>() } }
            val proposals = publishers.map { requireNotNull(it.classRegistry.layoutFor(VersionedReceipt::class).updatedVersion) }
            assertNotEquals(proposals[0].id, proposals[1].id)
            assertTrue(proposals.all { it.previousVersion == parent })
            val ready = CyclicBarrier(2)
            val pool = Executors.newFixedThreadPool(2)
            try {
                val commits = publishers.mapIndexed { index, publisher ->
                    pool.submit<Pair<VersionId, IllegalStateException?>> {
                        publisher.session().use { session ->
                            val data = session.put(VersionedReceipt(index, "candidate"))
                            ready.await(10, TimeUnit.SECONDS)
                            try {
                                session.commit()
                                data to null
                            } catch (conflict: IllegalStateException) {
                                data to conflict
                            }
                        }
                    }
                }
                val outcomes = commits.map { it.get(30, TimeUnit.SECONDS) }
                val success = outcomes.indices.single { outcomes[it].second == null }
                val rejected = 1 - success
                assertContains(outcomes[rejected].second!!.message.orEmpty(), "Layout ID for $name")
                (proposals[success].id to outcomes[success].first) to (proposals[rejected].id to outcomes[rejected].first)
            } finally {
                pool.shutdownNow()
            }
        }
        MVStoreByteStore(path).use { bytes ->
            val history = bytes.readSchema().history(winner.first.objectId)
            assertEquals(2, history.size)
            assertEquals(winner.first, history.last().id)
            bytes.session().use { session ->
                assertEquals(winner.first, session.schemaHead(name))
                assertEquals(winner.first, session.schemaHead(winner.first.objectId))
                assertEquals(winner.first, session.load(winner.second).type.typeId)
                assertFailsWith<NoSuchElementException> { session.load(loser.first, StorePartition.Meta) }
                assertFailsWith<NoSuchElementException> { session.load(loser.second) }
            }
        }
    }

    @Test
    fun schemaPublicationNeedsOnlyItsOwnTransactionAndNoLayoutScan() {
        MVStoreByteStore(directory.resolve("indexed-publication.mv")).use { bytes ->
            val snapshot = bytes.readSchema()
            var opened = 0
            val indexed = object : ByteStore by bytes {
                override fun session(): ByteStoreSession {
                    opened++
                    return object : ByteStoreSession by bytes.session() {
                        override fun loadAllByLayout(layoutId: VersionId, partition: StorePartition): List<Pair<VersionId, StoredObject>> =
                            error("Unexpected layout scan during publication")
                    }
                }
            }
            val store = indexed.objectStore(snapshot) { referenceClass<VersionedReceipt>() }
            store.publishSchema()
            assertEquals(1, opened)
            store.publishSchema()
            assertEquals(2, opened)
        }
    }

    @Test
    fun remembersLayoutPublicationOnlyAfterCommitAndSharesItWithOverlappingSessions() {
        MVStoreByteStore(directory.resolve("publication-cache.mv")).use { bytes ->
            val claims = mutableListOf<VersionId>()
            var failCommit = false
            val observed = object : ByteStore by bytes {
                override fun session(): ByteStoreSession {
                    val tx = bytes.session()
                    return object : ByteStoreSession by tx {
                        override fun advanceSchemaHead(className: String, expected: VersionId?, revision: VersionId) {
                            claims.add(revision)
                            tx.advanceSchemaHead(className, expected, revision)
                        }

                        override fun commit() {
                            if (failCommit) {
                                tx.rollback()
                                error("Injected commit failure")
                            }
                            tx.commit()
                        }
                    }
                }
            }
            val store = observed.objectStore { referenceClass<Receipt>() }
            val layout = store.classRegistry.layoutFor(Receipt::class).id
            store.session().use { session ->
                session.put(Receipt(0))
                session.rollback()
            }
            failCommit = true
            assertFailsWith<IllegalStateException> { store.publishSchema() }
            assertContains(claims, layout)
            assertTrue(bytes.readSchema().classLayouts.isEmpty())

            failCommit = false
            claims.clear()
            store.session().use { earlier ->
                val id = earlier.put(Receipt(1))
                store.publishSchema()
                assertContains(claims, layout)
                claims.clear()
                earlier.commit()
                store.publishSchema()
                store.session().use { session ->
                    assertEquals(Receipt(1), session.get(id, Receipt::class))
                    session.put(Receipt(2))
                    session.commit()
                }
                assertTrue(claims.isEmpty(), "Already committed revisions were published again")
            }
        }
    }

    @Test
    fun rememberedRevisionCannotRepublishOverANewerHead() {
        MVStoreByteStore(directory.resolve("publication-cache-head.mv")).use { bytes ->
            val old = bytes.objectStore { registerOriginalReceiptLayout() }
            old.publishSchema()
            val newer = bytes.objectStore { referenceClass<VersionedReceipt>() }
            newer.publishSchema()
            val rejected = old.session().use { session ->
                val id = session.put(VersionedReceipt(5, "stale"))
                val conflict = assertFailsWith<IllegalStateException> { session.commit() }
                assertContains(conflict.message.orEmpty(), VersionedReceipt::class.java.name)
                id
            }
            bytes.session().use { session ->
                assertEquals(newer.classRegistry.layoutFor(VersionedReceipt::class).id,
                    session.schemaHead(VersionedReceipt::class.java.name))
                assertEquals(null, session.probeType(rejected))
            }
        }
    }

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

    enum class Status { Waiting, Done }
    data class StatusReport(val groups: Map<String, List<Status?>>)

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

    @Test
    fun selectsDifferentReadBindingsForTwoLayoutVersions() {
        val name = "example.removed.VersionedReceipt"
        val number = StoredPropertyLayout("number", StoredTypeRef(
            requireNotNull(PrimitiveCodecs.idFor(Int::class)), false, TypeKind.Primitive,
        ))
        val note = StoredPropertyLayout("note", StoredTypeRef(
            requireNotNull(PrimitiveCodecs.idFor(String::class)), false, TypeKind.Primitive,
        ))
        val first = StoredClassLayout(VersionId(UUID.randomUUID()), StoredClassLayoutStructure(name, listOf(number)), null)
        val second = StoredClassLayout(first.id.next(), first.layout.copy(propertyLayouts = listOf(number, note)), first)
        MVStoreByteStore(directory.resolve("historic-ranges.mv")).use { store ->
            store.objectStore().session(StorePartition.Meta).use { session ->
                session.put(second)
                session.commit()
            }
            val id = VersionId(UUID.randomUUID())
            val secondId = id.next()
            store.session().use { session ->
                session.store(id, StoredType(first.id), byteArrayOf(0, 0, 0, 1))
                // Stored order is number then note, independent of reflected property order.
                session.store(secondId, StoredType(second.id), byteArrayOf(0, 0, 0, 2, 0, 0, 0, 1, 65))
                session.commit()
            }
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

    data class IncompatibleReceipt(val number: String)

    @Test
    fun generatedUuidRevisionsRemainDistinctAndSeekableInBothPartitions() {
        val file = directory.resolve("uuidv7-partitions.mv")
        val first = VersionId(UUID.randomUUID())
        val second = first.next()
        val sibling = first.next()
        assertNotEquals(second, sibling)
        for (revision in listOf(second, sibling)) {
            assertEquals(first.objectId, revision.objectId)
            assertEquals(7, revision.revisionId.version())
            assertEquals(2, revision.revisionId.variant())
            assertTrue(revision > first)
        }
        assertFailsWith<IllegalArgumentException> { VersionId(first.objectId, UUID.randomUUID()) }
        val greatest = maxOf(second, sibling)
        val type = StoredType(first)
        MVStoreByteStore(file).use { store ->
            store.session().use { session ->
                for (partition in StorePartition.entries) {
                    session.insert(greatest, type, byteArrayOf(3), partition)
                    session.insert(minOf(second, sibling), type, byteArrayOf(2), partition)
                    session.insert(first, type, byteArrayOf(1), partition)
                }
                session.commit()
            }
        }
        MVStoreByteStore(file).use { store ->
            store.session().use { session ->
                for (partition in StorePartition.entries) {
                    assertEquals(greatest, session.latestId(first.objectId, partition))
                    assertContentEquals(byteArrayOf(3), session.load(greatest, partition).bytes)
                }
            }
        }
    }

    @Test
    fun resolvesHardAndSoftReferencesAcrossUnsignedUuidOrderAndReopen() {
        val file = directory.resolve("reference-versions.mv")
        val history = UUID.fromString("89abcdef-0123-4567-89ab-cdef01234567")
        val originalId = VersionId(history, UUID.fromString("7fffffff-ffff-7fff-bfff-ffffffffffff"))
        val updatedId = VersionId(history, UUID.fromString("80000000-0000-7000-8000-000000000000"))
        val lastId = updatedId.next()
        val original = Message("original")
        val updated = Message("updated")
        val key = VersionKeyType.encode(updatedId)
        assertContentEquals(
            java.util.HexFormat.of().parseHex("89abcdef0123456789abcdef0123456780000000000070008000000000000000"),
            key,
        )
        assertEquals(updatedId, VersionKeyType.decode(key))
        assertTrue(VersionKeyType().compare(VersionKeyType.encode(originalId), key) < 0)

        val holderId = MVStoreByteStore(file).use { store ->
            val objects = store.objectStore {
                referenceClass(VersionedLinks::class) {
                    property(VersionedLinks::soft) { softReference() }
                }
            }
            objects.session().use { session ->
                session.put(originalId, original)
                val id = session.put(VersionedLinks(original, original))
                assertEquals(48, session.storeSession.load(id).bytes.size)
                val links = session.get(id, VersionedLinks::class)
                assertSame(links.hard, links.soft)
                session.commit()
                id
            }
        }

        MVStoreByteStore(file).use { store ->
            val objects = store.objectStore()
            objects.session().use { writer ->
                writer.put(updatedId, updated)
                writer.put(lastId, Message("uncommitted"))
                assertEquals(lastId, writer.latestId(history))
                objects.session().use { reader -> assertEquals(originalId, reader.latestId(history)) }
                writer.rollback()
            }
            objects.session().use { writer ->
                val links = writer.get(holderId, VersionedLinks::class)
                writer.put(updatedId, updated)
                assertSame(links, writer.get(holderId, VersionedLinks::class))
                assertSame(links.hard, links.soft)
                val latest = writer.getLatest(history, Message::class)
                assertEquals(updated, latest)
                assertSame(latest, writer.get(updatedId, Message::class))
                writer.commit()
            }
            objects.session().use { writer ->
                assertFailsWith<IllegalStateException> { writer.put(updatedId, Message("overwrite")) }
                assertFailsWith<IllegalStateException> { writer.commit() }
            }
        }

        MVStoreByteStore(file).use { store ->
            val objects = store.objectStore()
            objects.session().use { session ->
                assertEquals(updatedId, session.latestId(history))
                assertEquals(updated, session.getLatest(history, Message::class))
                assertEquals(VersionedLinks(original, updated), session.get(holderId, VersionedLinks::class))
                session.delete(updatedId)
                assertEquals(originalId, session.latestId(history))
                assertEquals(null, session.latestId(UUID(0, 0)))
            }
        }
    }

    data class VersionedLinks(val hard: Message, val soft: Message)

    @Test
    fun persistsRootPinsPerRevisionAndRollsBackPinChanges() {
        val file = directory.resolve("root-pins.mv")
        val missingId = VersionId(UUID.randomUUID())
        val (branchId, storedChildId) = MVStoreByteStore(file).use { store ->
            val objects = store.objectStore { referenceClass(GraphBranch::class) }
            val (branchId, storedChildId) = objects.session().use { session ->
                val rootId = session.put(GraphBranch(Message("child")))
                val child = session.get(rootId, GraphBranch::class).leaf
                val storedChildId = objects.classRegistry.layoutFor(Message::class).identityManager.obtainId(child)
                assertTrue(session.isPinned(rootId))
                assertFalse(session.isPinned(storedChildId))
                assertTrue(session.pin(storedChildId))
                assertFalse(session.pin(storedChildId))
                assertSame(child, session.get(storedChildId, Message::class))
                session.commit()
                rootId to storedChildId
            }
            objects.session().use { session ->
                assertTrue(session.unpin(storedChildId))
                assertFalse(session.unpin(storedChildId))
                assertFalse(session.isPinned(storedChildId))
                session.rollback()
            }
            branchId to storedChildId
        }

        MVStoreByteStore(file).use { store ->
            val objects = store.objectStore()
            val newChildId = storedChildId.next()
            objects.session().use { session ->
                assertTrue(session.isPinned(branchId))
                assertTrue(session.isPinned(storedChildId))
                session.put(newChildId, Message("new revision"), topLevel = false)
                assertFalse(session.isPinned(newChildId))
                assertTrue(session.unpin(storedChildId))
                assertFailsWith<NoSuchElementException> { session.pin(missingId) }
                assertFailsWith<NoSuchElementException> { session.unpin(missingId) }
                session.commit()
            }
            objects.session().use { session ->
                assertFalse(session.isPinned(storedChildId))
                assertFalse(session.isPinned(newChildId))
                assertEquals(Message("child"), session.get(branchId, GraphBranch::class).leaf)
            }
        }
    }

    @Test
    fun resolvesExactHardReferencesWhenMultipleGraphNodeVersionsCoexist() {
        val file = directory.resolve("hard-reference-graph.mv")
        val rootId = VersionId(UUID.randomUUID())
        val branchId = VersionId(UUID.randomUUID())
        val leafId = VersionId(UUID.randomUUID())
        val leafRevision = leafId.next()
        val branchRevision = branchId.next()
        val rootRevision = rootId.next()
        val originalLeaf = Message("original")
        val revisedLeaf = Message("revised")
        val originalBranch = GraphBranch(originalLeaf)
        val revisedBranch = GraphBranch(revisedLeaf)

        MVStoreByteStore(file).use { store ->
            val objects = store.objectStore { referenceClass(GraphRoot::class) }
            objects.session().use { session ->
                session.put(leafId, originalLeaf)
                session.put(branchId, originalBranch)
                session.put(rootId, GraphRoot(originalBranch, originalBranch, originalLeaf))
                session.commit()
            }
            objects.session().use { session ->
                session.put(leafRevision, revisedLeaf)
                session.put(branchRevision, revisedBranch)
                session.put(rootRevision, GraphRoot(originalBranch, revisedBranch, revisedLeaf))
                session.commit()
            }
        }

        MVStoreByteStore(file).use { store ->
            store.objectStore().session().use { session ->
                assertEquals(branchRevision, session.latestId(branchId.objectId))
                assertEquals(leafRevision, session.latestId(leafId.objectId))

                val original = session.get(rootId, GraphRoot::class)
                assertEquals(originalLeaf, original.left.leaf)
                assertSame(original.left, original.right)
                assertSame(original.left.leaf, original.direct)

                val revised = session.get(rootRevision, GraphRoot::class)
                assertEquals(originalLeaf, revised.left.leaf)
                assertEquals(revisedLeaf, revised.right.leaf)
                assertNotSame(revised.left, revised.right)
                assertNotSame(revised.left.leaf, revised.right.leaf)
                assertSame(revised.right.leaf, revised.direct)
            }
        }
    }

    data class GraphRoot(val left: GraphBranch, val right: GraphBranch, val direct: Message)
    data class GraphBranch(val leaf: Message)

    @Test
    fun referencedLeafSurvivesIdenticalAndConflictingRawRetriesAfterReopen() {
        val file = directory.resolve("immutable-leaf.mv")
        val leaf = Message("original")
        val (leafId, parentId) = MVStoreByteStore(file).use { bytes ->
            bytes.objectStore { referenceClass<GraphBranch>() }.session().use { session ->
                val leafId = session.put(leaf)
                val parentId = session.put(GraphBranch(leaf))
                session.commit()
                leafId to parentId
            }
        }
        MVStoreByteStore(file).use { bytes ->
            bytes.session().use { session ->
                val record = session.load(leafId)
                assertEquals(1L, record.incomingReferences)
                session.store(leafId, record.type, record.bytes.copyOf())
                assertFailsWith<IllegalStateException> { session.store(leafId, record.type, byteArrayOf()) }
                val parent = session.load(parentId)
                assertFailsWith<IllegalStateException> { session.store(leafId, parent.type, record.bytes) }
                // The raw API supplies zero outgoing edges, even when type and payload match.
                assertFailsWith<IllegalStateException> { session.store(parentId, parent.type, parent.bytes) }
                session.commit()
            }
        }
        MVStoreByteStore(file).use { bytes ->
            bytes.objectStore().session().use { session ->
                val restored = session.get(parentId, GraphBranch::class).leaf
                assertEquals(leaf, restored)
                assertSame(restored, session.get(leafId, Message::class))
                assertTrue(session.isPinned(leafId))
                assertEquals(1L, session.storeSession.load(leafId).incomingReferences)
            }
        }
    }

    @Test
    fun releasesSharedChildrenOnceAcrossRollbackAndReopen() {
        val file = directory.resolve("shared-child-collection.mv")
        val first = VersionId(UUID.randomUUID())
        val second = first.next()
        val childId = VersionId(UUID.randomUUID())
        val child = Message("shared")
        MVStoreByteStore(file).use { bytes ->
            val objects = bytes.objectStore { referenceClass(GraphRoot::class) }
            objects.session().use { session ->
                session.put(childId, child, topLevel = false)
                val branch = GraphBranch(child)
                val parent = GraphRoot(branch, branch, child)
                session.put(first, parent)
                session.put(first, parent)
                session.put(second, GraphRoot(branch, branch, child))
                session.delete(childId)
                // Two direct edges and one edge from the shared branch.
                assertEquals(3L, session.storeSession.load(childId).incomingReferences)
                session.commit()
            }
        }
        MVStoreByteStore(file).use { bytes ->
            bytes.objectStore().session().use { session ->
                session.delete(first)
                session.delete(first)
                assertEquals(2L, session.storeSession.load(childId).incomingReferences)
                session.rollback()
            }
            bytes.objectStore().session().use { session ->
                assertEquals(3L, session.storeSession.load(childId).incomingReferences)
                session.delete(first)
                session.delete(first)
                session.commit()
            }
        }
        MVStoreByteStore(file).use { bytes ->
            val objects = bytes.objectStore()
            objects.session().use { session ->
                assertEquals(null, session.find(first, GraphRoot::class))
                val surviving = session.get(second, GraphRoot::class)
                assertSame(surviving.direct, surviving.left.leaf)
                assertEquals(2L, session.storeSession.load(childId).incomingReferences)
                session.delete(second)
                assertEquals(null, session.find(childId, Message::class))
                session.rollback()
            }
            objects.session().use { session ->
                assertEquals(child, session.get(second, GraphRoot::class).direct)
                session.delete(second)
                session.commit()
            }
        }
        MVStoreByteStore(file).use { bytes ->
            bytes.session().use { session ->
                assertTrue(session.queryBytes { _, _, _ -> true }.isEmpty())
            }
        }
    }

    @Test
    fun failedEdgeInsertionCanBeCaughtWithoutCommittingPartialCounts() {
        val file = directory.resolve("missing-edge.mv")
        val type = StoredType(VersionId(UUID.randomUUID()))
        val target = VersionId(UUID.randomUUID())
        val source = VersionId(UUID.randomUUID())
        val missing = VersionId(UUID.randomUUID())
        MVStoreByteStore(file).use { bytes ->
            bytes.session().use { session ->
                session.insert(target, type, byteArrayOf())
                assertFailsWith<IllegalStateException> {
                    session.insert(source, type, byteArrayOf(), hardReferences = listOf(target, missing))
                }
                session.commit()
            }
        }
        MVStoreByteStore(file).use { bytes ->
            bytes.session().use { session ->
                assertEquals(0L, session.load(target).incomingReferences)
                assertFailsWith<NoSuchElementException> { session.load(source) }
            }
        }
    }

    @Test
    fun findReportsBothIdsForDamagedHardReference() {
        val file = directory.resolve("dangling-reference.mv")
        val damagedId = VersionId(UUID.randomUUID())
        val childId = VersionId(UUID.randomUUID())
        MVStoreByteStore(file).use { bytes ->
            val objects = bytes.objectStore { referenceClass(GraphBranch::class) }
            objects.session().use { session ->
                val child = Message("child")
                session.put(childId, child, topLevel = false)
                val parent = session.put(GraphBranch(child))
                val record = session.storeSession.load(parent)
                // Simulate an inconsistent raw import without an outgoing edge manifest.
                session.storeSession.store(damagedId, record.type, record.bytes)
                session.delete(parent)
                session.commit()
            }
            objects.session().use { session ->
                assertEquals(null, session.find(childId, Message::class))
                val failure = assertFailsWith<NoSuchElementException> { session.find(damagedId, GraphBranch::class) }
                assertTrue(failure.message.orEmpty().contains(damagedId.toString()))
                assertTrue(failure.message.orEmpty().contains(childId.toString()))
            }
        }
    }

    @Test
    fun pinnedChildSurvivesLastParentUntilExplicitDelete() {
        val file = directory.resolve("pinned-child-collection.mv")
        val childId = VersionId(UUID.randomUUID())
        val parentId = MVStoreByteStore(file).use { bytes ->
            bytes.objectStore { referenceClass(GraphBranch::class) }.session().use { session ->
                val child = Message("pinned")
                session.put(childId, child, topLevel = false)
                val parent = session.put(GraphBranch(child))
                session.pin(childId)
                session.delete(parent)
                assertEquals(0L, session.storeSession.load(childId).incomingReferences)
                session.commit()
                parent
            }
        }
        MVStoreByteStore(file).use { bytes ->
            bytes.objectStore().session().use { session ->
                assertEquals(null, session.find(parentId, GraphBranch::class))
                assertTrue(session.isPinned(childId))
                assertEquals(Message("pinned"), session.get(childId, Message::class))
                session.delete(childId)
                session.delete(childId)
                assertEquals(null, session.find(childId, Message::class))
                session.commit()
            }
        }
    }

    @Test
    fun reusesDecodedReferencesAcrossReadsInTheSameSession() {
        MVStoreByteStore(directory.resolve("repeated-graph-reads.mv")).use { store ->
            val loads = mutableListOf<VersionId>()
            val countingStore = object : ByteStore by store {
                override fun session(): ByteStoreSession {
                    val backing = store.session()
                    return object : ByteStoreSession by backing {
                        override fun load(id: VersionId, partition: StorePartition): StoredObject {
                            if (partition == StorePartition.Objects) loads.add(id)
                            return backing.load(id, partition)
                        }
                    }
                }
            }
            val objects = countingStore.objectStore { referenceClass(GraphRoot::class) }
            val leaf = Message("shared")
            val branch = GraphBranch(leaf)
            val (firstRootId, secondRootId, leafId) = objects.session().use { session ->
                val leafId = session.put(leaf)
                val first = session.put(GraphRoot(branch, branch, leaf))
                val second = session.put(GraphRoot(branch, branch, leaf))
                session.commit()
                Triple(first, second, leafId)
            }

            loads.clear()
            objects.session().use { session ->
                val first = session.get(firstRootId, GraphRoot::class)
                assertEquals(3, loads.size)
                assertSame(first, session.get(firstRootId, GraphRoot::class))
                assertSame(first, session.find(firstRootId, GraphRoot::class))
                assertSame(first.left, first.right)
                assertSame(first.left.leaf, first.direct)
                assertSame(first.direct, session.get(leafId, Message::class))
                assertEquals(3, loads.size)

                val second = session.get(secondRootId, GraphRoot::class)
                assertNotSame(first, second)
                assertSame(first.left, second.left)
                assertSame(first.direct, second.direct)
                assertEquals(listOf(secondRootId), loads.drop(3))

                val type = StoredType(objects.classRegistry.layoutFor(GraphRoot::class).versionId)
                assertSame(first, session.findAll<GraphRoot>(type).toMap().getValue(firstRootId))
                val queried = session.query<Any> { _, id, _ -> id == firstRootId }.single().second
                assertSame(first, queried)
                assertEquals(4, loads.size)

                session.delete(leafId)
                assertSame(first.direct, session.find(leafId, Message::class))
            }
        }
    }

    @Test
    fun retriesAMissingReadAndChecksCachedTypesAcrossASessionWrite() {
        MVStoreByteStore(directory.resolve("read-write-cache.mv")).use { store ->
            val objects = store.objectStore { referenceClasses(Message::class, GraphRoot::class) }
            objects.session().use { session ->
                val id = VersionId(UUID.randomUUID())
                assertEquals(null, session.find(id, Message::class))
                session.put(id, Message("first"))
                val first = session.get(id, Message::class)
                assertFailsWith<IllegalArgumentException> { session.get(id, GraphRoot::class) }

                val secondId = session.put(id.next(), Message("second"))
                assertSame(first, session.get(id, Message::class))
                assertEquals(Message("second"), session.get(secondId, Message::class))
                session.commit()
            }
        }
    }

    @Test
    fun keepsEqualObjectsWithDifferentIdsDistinctAcrossSessions() {
        MVStoreByteStore(directory.resolve("distinct-reference-reads.mv")).use { store ->
            val objects = store.objectStore { referenceClass(GraphRoot::class) }
            val left = Message("equal")
            val right = Message("equal")
            val id = objects.session().use { session ->
                session.put(GraphRoot(GraphBranch(left), GraphBranch(right), right)).also { session.commit() }
            }

            val first = objects.session().use { it.get(id, GraphRoot::class) }
            val second = objects.session().use { it.get(id, GraphRoot::class) }
            assertEquals(first, second)
            assertNotSame(first, second)
            assertNotSame(first.direct, second.direct)
            for (graph in listOf(first, second)) {
                assertEquals(graph.left.leaf, graph.right.leaf)
                assertNotSame(graph.left.leaf, graph.right.leaf)
                assertSame(graph.right.leaf, graph.direct)
            }
        }
    }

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

    data class ReceiptBox<T>(val value: T)
    data class BoxPair(val numbers: ReceiptBox<ArrayList<Int>>, val words: ReceiptBox<ArrayList<String>>)

    @Test
    fun scansExactNestedArgumentsOrAllInstantiationsOfOneLayout() {
        val path = directory.resolve("generic-scans.mv")
        val pair = BoxPair(ReceiptBox(arrayListOf(7)), ReceiptBox(arrayListOf("seven")))
        val (numbersId, wordsId) = MVStoreByteStore(path).use { bytes ->
            val objects = bytes.objectStore { referenceClass<BoxPair>() }
            val identity = objects.classRegistry.layoutFor(ReceiptBox::class).identityManager
            objects.session().use { session ->
                session.put(pair)
                session.commit()
                identity.obtainId(pair.numbers) to identity.obtainId(pair.words)
            }
        }
        MVStoreByteStore(path).use { bytes ->
            val (numbersType, wordsType) = bytes.session().use { raw ->
                raw.load(numbersId).type to raw.load(wordsId).type
            }
            assertEquals(numbersType.typeId, wordsType.typeId)
            assertEquals(numbersType.arguments.single().typeId, wordsType.arguments.single().typeId)
            assertNotEquals(numbersType.arguments.single().arguments, wordsType.arguments.single().arguments)
            bytes.objectStore().session().use { session ->
                assertEquals(listOf(numbersId to pair.numbers), session.findAll<ReceiptBox<ArrayList<Int>>>(numbersType))
                assertEquals(listOf(wordsId to pair.words), session.findAll<ReceiptBox<ArrayList<String>>>(wordsType))
                assertTrue(session.findAll<ReceiptBox<*>>(StoredType(numbersType.typeId)).isEmpty())
                assertEquals(mapOf(numbersId to pair.numbers, wordsId to pair.words),
                    session.findAllByLayout<ReceiptBox<*>>(numbersType.typeId).toMap())
            }
        }
    }

    data class ReceiptLinks(val hard: ReceiptBox<VersionedReceipt>, val soft: VersionedReceipt)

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

    private fun ClassRegistryBuilder.registerOriginalReceiptLayout() {
        val constructorFactory = ValueConstructorObjectBuilderStrategy().factory(VersionedReceipt::class)
        referenceClass(VersionedReceipt::class) {
            setObjectBuilderFactory(object : ObjectBuilderFactory<VersionedReceipt> by constructorFactory {
                override fun resolveProperties() = setOf(VersionedReceipt::number)
            })
        }
    }

    @Test
    fun roundTripsAThreeParameterClassUsingValueDelegates() {
        val file = directory.resolve("generic-delegates.mv")
        val original = TripleBox("receipt", arrayListOf(Receipt(42), null), true)

        val (id, storedArguments) = MVStoreByteStore(file).use { store ->
            val server = store.objectStore { referenceClasses(TripleBox::class, Receipt::class) }
            server.session().use { session ->
                val context = session.codecContext
                val receiptLayout = server.classRegistry.layoutFor(Receipt::class)
                val name = TypeRef<String>(checkNotNull(PrimitiveCodecs.idFor(String::class)), false, TypeKind.Primitive)
                val item = TypeRef<Receipt>(receiptLayout.id, false, TypeKind.ReferenceType)
                val flag = TypeRef<Boolean>(checkNotNull(PrimitiveCodecs.idFor(Boolean::class)), false, TypeKind.Primitive)
                val delegates = listOf(context.argumentFor(name), context.argumentFor(item), context.argumentFor(flag))
                val codec = context.getCodecByClass(TripleBox::class)
                val id = context.store(original, codec, delegates)
                val stored = session.storeSession.load(id).type.arguments
                assertEquals(listOf(name.typeId, item.typeId, flag.typeId), stored.map { assertIs<StoredTypeRef>(it).typeId })
                session.commit()
                id to stored
            }
        }

        MVStoreByteStore(file).use { store ->
            val server = store.objectStore()
            server.session().use { session ->
                assertEquals(storedArguments, session.storeSession.load(id).type.arguments)
                assertEquals(original, session.get(id, TripleBox::class))
            }
        }
    }

    @Test
    fun roundTripsPolymorphicGenericSubtypesWithReorderedAndNestedArguments() {
        val file = directory.resolve("generic-subtypes.mv")
        val original = PolymorphicGenerics(
            Swapped(Receipt(42), "inline"),
            NestedFixed(arrayListOf(Receipt(43))),
        )
        val id = MVStoreByteStore(file).use { store ->
            val server = store.objectStore {
                valueClasses(GenericBase::class, Swapped::class)
                referenceClasses(NestedFixed::class, Receipt::class)
                referenceClass(PolymorphicGenerics::class) {
                    property(PolymorphicGenerics::reference) { typeKind = TypeKind.ReferenceType }
                }
            }
            server.session().use { session -> session.put(original).also { session.commit() } }
        }

        MVStoreByteStore(file).use { store ->
            val server = store.objectStore()
            server.session().use { session ->
                val fields = assertIs<Map<*, *>>(store.readSchema().readPayload(store.session().use { it.load(id) }))
                val inline = assertIs<Map<*, *>>(fields["inline"])
                assertIs<VersionId>(inline["x"])
                assertEquals("inline", inline["y"])
                assertIs<VersionId>(fields["reference"])
                val restored = session.get(id, PolymorphicGenerics::class)
                assertIs<Swapped<*, *>>(restored.inline)
                val reference = assertIs<NestedFixed<*>>(restored.reference)
                assertEquals(original, restored)
                val layout = server.classRegistry.layoutFor(NestedFixed::class)
                val record = session.storeSession.load(layout.identityManager.obtainId(reference))
                assertEquals(layout.id, record.type.typeId)
                val childType = assertIs<StoredTypeRef>(record.type.arguments.single())
                assertEquals(server.classRegistry.layoutFor(Receipt::class).id, childType.typeId)
            }
        }
    }

    @Test
    fun rejectsAPolymorphicSubtypeWithAnUnboundRuntimeParameter() {
        val file = directory.resolve("unbound-subtype.mv")
        MVStoreByteStore(file).use { store ->
            val server = store.objectStore {
                valueClasses(GenericBase::class, UnboundSubtype::class)
                referenceClass(UnboundHolder::class)
            }
            server.session().use { session ->
                val failure = assertFailsWith<IllegalArgumentException> {
                    session.put(UnboundHolder(UnboundSubtype("bound", 42)))
                }
                assertContains(checkNotNull(failure.message), "Cannot infer type parameter Y")
            }
        }
    }

    @Test
    fun roundTripsNestedTypeArgumentsAcrossReopen() {
        val file = directory.resolve("nested-type-arguments.mv")
        val original = NestedReceipts(arrayListOf(arrayListOf(Receipt(42), null), arrayListOf()))
        val (id, containerId) = MVStoreByteStore(file).use { store ->
            val server = store.objectStore {
                referenceClass(NestedReceipts::class) {
                    property(NestedReceipts::values) { typeKind = TypeKind.ReferenceType }
                }
            }
            val id = server.session().use { session -> session.put(original).also { session.commit() } }
            val containerId = server.classRegistry.layoutFor(ArrayList::class).identityManager.obtainId(original.values)
            id to containerId
        }

        MVStoreByteStore(file).use { store ->
            val server = store.objectStore()
            server.session().use { session ->
                val restored = session.get(id, NestedReceipts::class)
                assertEquals(original, restored)
                val innerType = assertIs<StoredTypeRef>(session.storeSession.load(containerId).type.arguments.single())
                val receiptType = innerType.arguments.single()
                assertEquals(
                    StoredTypeRef(server.classRegistry.layoutFor(Receipt::class).id, true, TypeKind.ReferenceType),
                    receiptType,
                )
            }
        }
    }

    @Test
    fun oneByteStoreTransactionCanAddressTheSameKeyInBothPartitions() {
        val file = directory.resolve("partition-operations.mv")
        val id = VersionId(UUID.randomUUID())
        val type = StoredType(VersionId(UUID.randomUUID()))
        val objectBytes = byteArrayOf(1)
        val metadataBytes = byteArrayOf(2)
        MVStoreByteStore(file).use { store ->
            store.session().use { session ->
                assertTrue(session.insert(id, type, metadataBytes, StorePartition.Meta))
                assertTrue(session.insert(id, type, objectBytes))
                session.commit()
            }
            store.session().use { session ->
                session.delete(id, StorePartition.Meta)
                assertFailsWith<NoSuchElementException> { session.load(id, StorePartition.Meta) }
                assertContentEquals(objectBytes, session.load(id).bytes)
                session.delete(id)
                session.rollback()
            }
        }
        MVStoreByteStore(file).use { store ->
            store.session().use { session ->
                assertContentEquals(objectBytes, session.load(id).bytes)
                assertContentEquals(metadataBytes, session.load(id, StorePartition.Meta).bytes)
            }
        }
    }

    @Test
    fun failedParentEncoderRollsBackChildAndEarlierWritesOnCommit() {
        val path = directory.resolve("failed-graph-write.mv")
        val childId = VersionId(UUID.randomUUID())
        val failure = IllegalStateException("failed after encoding child")
        MVStoreByteStore(path).use { bytes ->
            val objects = bytes.objectStore {
                referenceClass<Message>()
                referenceClass<GraphBranch> {
                    codecFormat("test.failing-branch", 1u)
                    encoder { context, branch ->
                        context.writeHardReference(this, context.store(childId, branch.leaf))
                        throw failure
                    }
                    decoder { _, _ -> error("No failed graph should be readable") }
                }
            }
            objects.session().use { session ->
                val earlier = session.put(Message("earlier write"))
                assertSame(failure, assertFailsWith<IllegalStateException> {
                    session.put(GraphBranch(Message("child")))
                })
                assertEquals(Message("child"), session.get(childId, Message::class))
                assertTrue(session.isPinned(earlier))
                assertSame(failure, assertFailsWith<IllegalStateException> { session.commit() }.cause)
            }
        }
        MVStoreByteStore(path).use { bytes ->
            bytes.session().use { session ->
                for (partition in StorePartition.entries) {
                    assertTrue(session.queryBytes(partition) { _, _, _ -> true }.isEmpty())
                }
            }
        }
    }

    @Test
    fun sessionsIsolatePendingWritesAndEndIndependently() {
        val file = directory.resolve("sessions.mv")
        val committedId = VersionId(UUID.randomUUID())
        val discardedId = VersionId(UUID.randomUUID())
        val type = StoredType(VersionId(UUID.randomUUID()))
        val payload = byteArrayOf(42)

        MVStoreByteStore(file).use { store ->
            store.session().use { writer ->
                store.session().use { other ->
                    writer.store(committedId, type, payload)
                    other.store(discardedId, type, payload)
                    assertContentEquals(payload, writer.load(committedId).bytes)
                    assertFailsWith<NoSuchElementException> { other.load(committedId) }
                    assertFailsWith<NoSuchElementException> { writer.load(discardedId) }

                    other.rollback()
                    assertFailsWith<IllegalStateException> { other.store(discardedId, type, payload) }
                    assertContentEquals(payload, writer.load(committedId).bytes)
                    writer.readSchema()
                    store.session().use { observer ->
                        assertFailsWith<NoSuchElementException> { observer.load(committedId) }
                        writer.commit()
                        assertContentEquals(payload, observer.load(committedId).bytes)
                    }
                    assertFailsWith<IllegalStateException> { writer.load(committedId) }
                }
            }
        }

        MVStoreByteStore(file).use { store ->
            store.session().use { reader ->
                assertContentEquals(payload, reader.load(committedId).bytes)
                assertFailsWith<NoSuchElementException> { reader.load(discardedId) }
            }
        }
    }

    @Test
    fun concurrentSessionOpensAreEnrolledOrRejectedDuringShutdown() {
        val openers = 8
        val executor = Executors.newFixedThreadPool(openers + 1)
        try {
            repeat(12) { round ->
                val file = directory.resolve("open-close-$round.mv")
                val pendingId = VersionId(UUID.randomUUID())
                MVStoreByteStore(file).use { store ->
                    val pending = store.session()
                    pending.store(pendingId, StoredType(pendingId), byteArrayOf(1))
                    val start = CyclicBarrier(openers + 1)
                    val firstOpen = CountDownLatch(1)
                    val attempts = (1..openers).map {
                        executor.submit<List<MVSession>> {
                            start.await(10, TimeUnit.SECONDS)
                            buildList {
                                repeat(8) {
                                    try {
                                        add(store.session())
                                        firstOpen.countDown()
                                    } catch (closed: IllegalStateException) {
                                        assertEquals("Object store is closed", closed.message)
                                        return@buildList
                                    }
                                }
                            }
                        }
                    }
                    val shutdown = executor.submit {
                        start.await(10, TimeUnit.SECONDS)
                        check(firstOpen.await(10, TimeUnit.SECONDS))
                        store.close()
                    }
                    shutdown.get(10, TimeUnit.SECONDS)
                    val opened = attempts.flatMap { it.get(10, TimeUnit.SECONDS) }
                    for (session in opened + pending) {
                        session.close() // Already rolled back, even for sessions opened during the race.
                        assertFailsWith<IllegalStateException> { session.commit() }
                    }
                    assertFailsWith<IllegalStateException> { store.session() }
                }
                MVStoreByteStore(file).use { reopened ->
                    reopened.session().use { session ->
                        assertFailsWith<NoSuchElementException> { session.load(pendingId) }
                    }
                }
            }
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun closingSessionsAndStoreRollsBackUnfinishedTransactions() {
        val file = directory.resolve("unfinished.mv")
        val sessionId = VersionId(UUID.randomUUID())
        val storeId = VersionId(UUID.randomUUID())
        val type = StoredType(VersionId(UUID.randomUUID()))
        val payload = byteArrayOf(42)

        val unfinished = MVStoreByteStore(file).use { store ->
            store.session().use { it.store(sessionId, type, payload) }
            store.session().also {
                assertFailsWith<NoSuchElementException> { it.load(sessionId) }
                it.store(storeId, type, payload)
            }
        }
        assertFailsWith<IllegalStateException> { unfinished.commit() }

        MVStoreByteStore(file).use { store ->
            store.session().use { reader ->
                assertFailsWith<NoSuchElementException> { reader.load(sessionId) }
                assertFailsWith<NoSuchElementException> { reader.load(storeId) }
            }
        }
    }

    @Test
    fun recoversAnUnfinishedTransactionAfterAnInterruptedClose() {
        val file = directory.resolve("recovery.mv")
        val pendingId = VersionId(UUID.randomUUID())
        val committedId = VersionId(UUID.randomUUID())
        val type = StoredType(VersionId(UUID.randomUUID()))
        val payload = byteArrayOf(42)
        MVStoreByteStore(file).use { store ->
            store.session().use {
                it.store(committedId, type, payload)
                it.commit()
            }
        }

        val database = MVStore.Builder().fileName(file.toString()).autoCommitDisabled().open()
        try {
            val transactions = TransactionStore(database).also { it.init() }
            val pending = transactions.begin().openMap(
                "hardgraph.objects.v14.tx", VersionKeyType(), ByteArrayDataType.INSTANCE,
            )
            pending[VersionKeyType.encode(pendingId)] = checkNotNull(pending[VersionKeyType.encode(committedId)])
            database.commit()
        } finally {
            database.closeImmediately()
        }

        MVStoreByteStore(file).use { store ->
            store.session().use { reader ->
                assertContentEquals(payload, reader.load(committedId).bytes)
                assertFailsWith<NoSuchElementException> { reader.load(pendingId) }
            }
        }
    }

    @Test
    fun persistsPayloadAndMetadataTogetherAcrossReopen() {
        val file = directory.resolve("objects.mv")
        val id = VersionId(UUID.randomUUID())
        val nextId = id.next()
        val originalType = StoredType(VersionId(UUID.randomUUID()))
        val replacementType = StoredType(
            typeId = VersionId(UUID.randomUUID()),
            elementType = StoredTypeRef(VersionId(UUID.randomUUID()), true, TypeKind.ReferenceType),
            mapKeyType = StoredTypeRef(VersionId(UUID.randomUUID()), false, TypeKind.ValueType),
        )
        val original = byteArrayOf(0, -1, 42)
        MVStoreByteStore(file).use { backend ->
            backend.session().use { store ->
                assertFailsWith<NoSuchElementException> { store.load(id) }
                store.store(id, originalType, original)
                original[0] = 99
                store.load(id).bytes[1] = 99
                store.commit()
            }
        }

        MVStoreByteStore(file).use { backend ->
            backend.session().use { store ->
                val record = store.load(id)
                assertEquals(originalType, record.type)
                assertContentEquals(byteArrayOf(0, -1, 42), record.bytes)
                store.store(nextId, replacementType, byteArrayOf())
                store.commit()
            }
        }

        MVStoreByteStore(file).use { backend ->
            backend.session().use { store ->
                val record = store.load(nextId)
                assertEquals(replacementType, record.type)
                assertContentEquals(byteArrayOf(), record.bytes)
            }
        }
    }

    @Test
    fun rollsBackPendingInsertsAfterAConflictingRawWrite() {
        val file = directory.resolve("rollback.mv")
        val originalId = VersionId(UUID.randomUUID())
        val newId = VersionId(UUID.randomUUID())
        val originalType = StoredType(VersionId(UUID.randomUUID()))
        val replacementType = StoredType(VersionId(UUID.randomUUID()))
        val original = byteArrayOf(1)
        val replacement = byteArrayOf(2)

        MVStoreByteStore(file).use { backend ->
            backend.session().use { store ->
                store.store(newId, replacementType, replacement)
                store.rollback()
            }
            backend.session().use { store ->
                assertFailsWith<NoSuchElementException> { store.load(newId) }

                store.store(originalId, originalType, original)
                store.commit()
            }
            backend.session().use { store ->
                assertFailsWith<IllegalStateException> { store.store(originalId, replacementType, replacement) }
                store.store(newId, replacementType, replacement)
                assertEquals(originalType, store.load(originalId).type)
                assertContentEquals(replacement, store.load(newId).bytes)
                store.rollback()
            }
            backend.session().use { store ->
                assertEquals(originalType, store.load(originalId).type)
                assertContentEquals(original, store.load(originalId).bytes)
                assertFailsWith<NoSuchElementException> { store.load(newId) }

                store.store(newId, replacementType, replacement)
                store.commit()
            }
        }

        MVStoreByteStore(file).use { backend ->
            backend.session().use { store ->
                assertContentEquals(original, store.load(originalId).bytes)
                assertContentEquals(replacement, store.load(newId).bytes)
            }
        }
    }

    @Test
    fun closeDiscardsPendingWritesEvenWhenTheyExceedTheDefaultAutoCommitBuffer() {
        val file = directory.resolve("close.mv")
        val committedId = VersionId(UUID.randomUUID())
        val pendingIds = List(32) { VersionId(UUID.randomUUID()) }
        val type = StoredType(VersionId(UUID.randomUUID()))
        val committed = byteArrayOf(1)
        val pending = ByteArray(1024 * 1024) { 2 }

        MVStoreByteStore(file).use { backend ->
            backend.session().use { store ->
                store.store(committedId, type, committed)
                store.commit()
            }
            // Leave this session open so closing the store exercises rollback.
            val pendingSession = backend.session()
            pendingSession.delete(committedId)
            for (id in pendingIds) {
                pendingSession.store(id, type, pending)
            }
        }

        MVStoreByteStore(file).use { backend ->
            backend.session().use { store ->
                assertContentEquals(committed, store.load(committedId).bytes)
                for (id in pendingIds) {
                    assertFailsWith<NoSuchElementException> { store.load(id) }
                }
            }
        }
    }

    @Test
    fun decodesAnObjectFromAReopenedStore() {
        val file = directory.resolve("objects.mv")
        val message = Message("Grüße")
        val (id, registry) = MVStoreByteStore(file).use { store ->
            testClasses(store) { referenceClass(Message::class) }.use { fixture ->
                val id = fixture.session.put(message)
                fixture.session.commit()
                id to fixture.classRegistry
            }
        }

        MVStoreByteStore(file).use { store ->
            testClasses(store, registry).use { fixture ->
                assertEquals(message, fixture.session.get(id, Message::class))
            }
        }
    }

    @Test
    fun reloadsRegistryMetadataAndDecodesAnObjectGraphAfterReopen() {
        val file = directory.resolve("metadata.mv")
        val message = Message("Grüße")
        val original = Envelope(message, message)
        val (id, layoutIds) = MVStoreByteStore(file).use { store ->
            val server = store.objectStore { referenceClasses(Envelope::class, Message::class) }
            val id = server.session().use { session ->
                session.put(original).also { session.commit() }
            }
            id to server.classRegistry.classes
                .filter { it.kClass in setOf(Envelope::class, Message::class, Any::class) }
                .associate { it.kClass to it.id }
        }

        MVStoreByteStore(file).use { store ->
            val server = store.objectStore { referenceClasses(Message::class, Envelope::class) }
            val registry = server.classRegistry
            assertEquals(layoutIds, registry.classes.filter { it.kClass in layoutIds }.associate { it.kClass to it.id })
            assertEquals(layoutIds.values.toSet(), storedLayoutIds(store))
            val envelopeTypeId = registry.layoutFor(Envelope::class).id
            val messageTypeId = registry.layoutFor(Message::class).id
            assertNotEquals(envelopeTypeId, messageTypeId)

            server.session().use { session ->
                assertEquals(envelopeTypeId, session.storeSession.load(id).type.typeId)
                val restored = session.get(id, Envelope::class)
                assertEquals(original, restored)
                assertSame(restored.first, restored.second)
                val messageId = registry.layoutFor(Message::class).identityManager.obtainId(restored.first)
                assertEquals(messageTypeId, session.storeSession.load(messageId).type.typeId)
            }
        }
    }

    @Test
    fun preservesExistingAndNewLayoutIdsAcrossReopen() {
        val file = directory.resolve("extended-registry.mv")
        val message = Message("Grüße")
        val receipt = Receipt(42)

        val (messageId, originalLayoutIds) = MVStoreByteStore(file).use { store ->
            val server = store.objectStore { referenceClass(Message::class) }
            val id = server.session().use { session ->
                session.put(message).also { session.commit() }
            }
            id to server.classRegistry.classes.filter { it.kClass == Message::class || it.kClass == Receipt::class }.associate { it.kClass to it.id }
        }

        val (receiptId, receiptLayoutId) = MVStoreByteStore(file).use { store ->
            val server = store.objectStore { referenceClass(Receipt::class) }
            val layoutIds = server.classRegistry.classes.filter { it.kClass == Message::class || it.kClass == Receipt::class }.associate { it.kClass to it.id }
            val newLayoutId = layoutIds.getValue(Receipt::class)
            assertEquals(originalLayoutIds, layoutIds - Receipt::class)
            assertFalse(newLayoutId in originalLayoutIds.values)
            val id = server.session().use { session ->
                session.put(receipt).also { session.commit() }
            }
            id to newLayoutId
        }

        MVStoreByteStore(file).use { store ->
            val server = store.objectStore()
            val layoutIds = server.classRegistry.classes.filter { it.kClass == Message::class || it.kClass == Receipt::class }.associate { it.kClass to it.id }
            assertEquals(originalLayoutIds + (Receipt::class to receiptLayoutId), layoutIds)
            server.session().use { session ->
                assertEquals(message, session.get(messageId, Message::class))
                assertEquals(receipt, session.get(receiptId, Receipt::class))
            }
        }
    }

    @Test
    fun persistsOnlyTheCommittedSessionsObjectAndLayout() {
        val file = directory.resolve("session-metadata.mv")
        val message = Message("committed")
        val receipt = Receipt(42)
        val (messageId, receiptId, committedLayoutIds) = MVStoreByteStore(file).use { store ->
            val committingServer = store.objectStore { referenceClass(Message::class) }
            val rollingBackServer = store.objectStore { referenceClass(Receipt::class) }

            committingServer.session().use { writer ->
                rollingBackServer.session().use { other ->
                    val messageId = writer.put(message)
                    val receiptId = other.put(receipt)
                    assertEquals(receipt, other.get(receiptId, Receipt::class))

                    writer.commit()
                    other.rollback()
                    Triple(messageId, receiptId, committingServer.classRegistry.classes.filter { it.kClass == Message::class }.associate { it.kClass to it.id })
                }
            }
        }

        MVStoreByteStore(file).use { store ->
            val server = store.objectStore()
            val layoutIds = server.classRegistry.classes.filter { it.kClass == Message::class || it.kClass == Receipt::class }.associate { it.kClass to it.id }
            assertEquals(committedLayoutIds, layoutIds)
            assertFalse(Receipt::class in layoutIds)
            server.session().use { session ->
                assertEquals(committedLayoutIds.getValue(Message::class), session.storeSession.load(messageId).type.typeId)
                assertEquals(message, session.get(messageId, Message::class))
                assertFailsWith<NoSuchElementException> { session.storeSession.load(receiptId) }
            }
        }
    }

    @Test
    fun persistsObjectsAndLayoutsFromTwoOverlappingCommits() {
        val file = directory.resolve("overlapping-commits.mv")
        val message = Message("first commit")
        val receipt = Receipt(42)
        val (messageRecord, receiptRecord) = MVStoreByteStore(file).use { store ->
            store.objectStore().session().use { it.commit() }
            val firstServer = store.objectStore { referenceClass(Message::class) }
            val secondServer = store.objectStore { referenceClass(Receipt::class) }
            firstServer.session().use { first ->
                secondServer.session().use { second ->
                    val messageId = first.put(message)
                    val receiptId = second.put(receipt)
                    first.commit()
                    second.commit()
                    (messageId to firstServer.classRegistry.layoutFor(Message::class).id) to
                        (receiptId to secondServer.classRegistry.layoutFor(Receipt::class).id)
                }
            }
        }

        MVStoreByteStore(file).use { store ->
            val server = store.objectStore()
            val (messageId, messageLayoutId) = messageRecord
            val (receiptId, receiptLayoutId) = receiptRecord
            assertEquals(messageLayoutId, server.classRegistry.layoutFor(Message::class).id)
            assertEquals(receiptLayoutId, server.classRegistry.layoutFor(Receipt::class).id)
            server.session().use { session ->
                assertEquals(message, session.get(messageId, Message::class))
                assertEquals(receipt, session.get(receiptId, Receipt::class))
            }
        }
    }

    @Test
    fun commitsTwoOverlappingSessionsUsingTheSamePersistedLayoutId() {
        val file = directory.resolve("shared-layout-commits.mv")
        val firstReceipt = Receipt(42)
        val secondReceipt = Receipt(43)
        val layoutId = MVStoreByteStore(file).use { store ->
            val server = store.objectStore { referenceClass(Receipt::class) }
            server.session().use { session ->
                val id = session.put(Receipt(0))
                session.delete(id)
                session.commit()
            }
            server.classRegistry.layoutFor(Receipt::class).id
        }

        val (firstId, secondId) = MVStoreByteStore(file).use { store ->
            val firstServer = store.objectStore()
            val secondServer = store.objectStore()
            assertEquals(layoutId, firstServer.classRegistry.layoutFor(Receipt::class).id)
            assertEquals(layoutId, secondServer.classRegistry.layoutFor(Receipt::class).id)
            firstServer.session().use { first ->
                secondServer.session().use { second ->
                    val firstId = first.put(firstReceipt)
                    val secondId = second.put(secondReceipt)
                    first.commit()
                    second.commit()
                    firstId to secondId
                }
            }
        }

        MVStoreByteStore(file).use { store ->
            val server = store.objectStore()
            assertEquals(layoutId, server.classRegistry.layoutFor(Receipt::class).id)
            server.session().use { session ->
                assertEquals(layoutId, session.storeSession.load(firstId).type.typeId)
                assertEquals(layoutId, session.storeSession.load(secondId).type.typeId)
                assertEquals(firstReceipt, session.get(firstId, Receipt::class))
                assertEquals(secondReceipt, session.get(secondId, Receipt::class))
            }
        }
    }

    @Test
    fun preservesTheSharedLayoutWhenOneOverlappingSessionRollsBack() {
        val file = directory.resolve("shared-layout-rollback.mv")
        val committed = Receipt(42)
        val discarded = Receipt(43)
        val layoutId = MVStoreByteStore(file).use { store ->
            val server = store.objectStore { referenceClass(Receipt::class) }
            server.session().use { session ->
                val id = session.put(Receipt(0))
                session.delete(id)
                session.commit()
            }
            server.classRegistry.layoutFor(Receipt::class).id
        }

        val (committedId, discardedId) = MVStoreByteStore(file).use { store ->
            val firstServer = store.objectStore()
            val secondServer = store.objectStore()
            firstServer.session().use { first ->
                secondServer.session().use { second ->
                    val firstId = first.put(committed)
                    val secondId = second.put(discarded)
                    assertEquals(layoutId, first.storeSession.load(firstId).type.typeId)
                    assertEquals(layoutId, second.storeSession.load(secondId).type.typeId)
                    first.commit()
                    second.rollback()
                    firstId to secondId
                }
            }
        }

        MVStoreByteStore(file).use { store ->
            val server = store.objectStore()
            assertEquals(layoutId, server.classRegistry.layoutFor(Receipt::class).id)
            server.session().use { session ->
                assertEquals(layoutId, session.storeSession.load(committedId).type.typeId)
                assertEquals(committed, session.get(committedId, Receipt::class))
                assertFailsWith<NoSuchElementException> { session.get(discardedId, Receipt::class) }
            }
        }
    }

    @Test
    fun rejectsAConflictingLayoutIdFromAnOverlappingSession() {
        val file = directory.resolve("conflicting-layouts.mv")
        val committed = Receipt(42)
        val rejected = Receipt(43)
        val (committedId, rejectedId, committedLayoutId) = MVStoreByteStore(file).use { store ->
            // Share the default layout IDs so the conflict is specific to Receipt.
            store.objectStore().session().use { it.commit() }
            val firstServer = store.objectStore { referenceClass(Receipt::class) }
            val secondServer = store.objectStore { referenceClass(Receipt::class) }
            val firstLayoutId = firstServer.classRegistry.layoutFor(Receipt::class).id
            val secondLayoutId = secondServer.classRegistry.layoutFor(Receipt::class).id
            assertNotEquals(firstLayoutId, secondLayoutId)

            firstServer.session().use { first ->
                secondServer.session().use { second ->
                    val firstId = first.put(committed)
                    val secondId = second.put(rejected)
                    assertNotEquals(firstId, secondId)
                    assertEquals(secondLayoutId, second.storeSession.load(secondId).type.typeId)
                    first.commit()
                    val failure = assertFailsWith<IllegalStateException> { second.commit() }
                    assertContains(checkNotNull(failure.message), "Layout ID for ${Receipt::class.java.name}")
                    Triple(firstId, secondId, firstLayoutId)
                }
            }
        }

        val retriedId = MVStoreByteStore(file).use { store ->
            val server = store.objectStore()
            assertEquals(committedLayoutId, server.classRegistry.layoutFor(Receipt::class).id)
            assertEquals(setOf(committedLayoutId, server.classRegistry.layoutFor(Any::class).id), storedLayoutIds(store))
            server.session().use { session ->
                assertEquals(committedLayoutId, session.storeSession.load(committedId).type.typeId)
                assertEquals(committed, session.get(committedId, Receipt::class))
                assertFailsWith<NoSuchElementException> { session.storeSession.load(rejectedId) }
                val id = session.put(rejected)
                assertEquals(committedLayoutId, session.storeSession.load(id).type.typeId)
                session.commit()
                id
            }
        }

        MVStoreByteStore(file).use { store ->
            val server = store.objectStore()
            assertEquals(committedLayoutId, server.classRegistry.layoutFor(Receipt::class).id)
            server.session().use { session ->
                assertEquals(committedLayoutId, session.storeSession.load(committedId).type.typeId)
                assertEquals(committedLayoutId, session.storeSession.load(retriedId).type.typeId)
                assertEquals(committed, session.get(committedId, Receipt::class))
                assertEquals(rejected, session.get(retriedId, Receipt::class))
            }
        }
    }

    @Test
    fun rollbackDiscardsNewLayoutAndObjectAcrossReopen() {
        val file = directory.resolve("rolled-back-registry.mv")
        val message = Message("Grüße")
        val receipt = Receipt(42)

        val (messageId, originalLayoutIds) = MVStoreByteStore(file).use { store ->
            val server = store.objectStore { referenceClass(Message::class) }
            val id = server.session().use { session ->
                session.put(message).also { session.commit() }
            }
            id to server.classRegistry.classes.filter { it.kClass == Message::class || it.kClass == Receipt::class }.associate { it.kClass to it.id }
        }

        val (receiptId, receiptLayoutId) = MVStoreByteStore(file).use { store ->
            val server = store.objectStore { referenceClass(Receipt::class) }
            val layoutId = server.classRegistry.layoutFor(Receipt::class).id
            val id = server.session().use { session ->
                val id = session.put(receipt)
                assertEquals(layoutId, session.storeSession.load(id).type.typeId)
                assertEquals(receipt, session.get(id, Receipt::class))
                session.rollback()
                id
            }
            id to layoutId
        }

        MVStoreByteStore(file).use { store ->
            val server = store.objectStore()
            val layoutIds = server.classRegistry.classes.filter { it.kClass == Message::class || it.kClass == Receipt::class }.associate { it.kClass to it.id }
            assertFalse(Receipt::class in layoutIds)
            assertFalse(receiptLayoutId in layoutIds.values)
            assertEquals(originalLayoutIds, layoutIds)
            server.session().use { session ->
                assertFailsWith<NoSuchElementException> { session.storeSession.load(receiptId) }
                assertEquals(message, session.get(messageId, Message::class))
            }
        }
    }

    @Test
    fun retriesAnObjectGraphInANewSessionAfterRollback() {
        val file = directory.resolve("retry.mv")
        val message = Message("retry")
        val original = Envelope(message, message)
        val (id, registry) = MVStoreByteStore(file).use { store ->
            val (firstId, messageId, registry) = testClasses(store) {
                referenceClasses(Envelope::class, Message::class)
            }.use { fixture ->
                val firstId = fixture.session.put(original)
                val messageId = fixture.classRegistry.layoutFor(Message::class).identityManager.obtainId(message)
                assertEquals(original, fixture.session.get(firstId, Envelope::class))
                fixture.session.rollback()
                Triple(firstId, messageId, fixture.classRegistry)
            }

            testClasses(store, registry).use { fixture ->
                assertFailsWith<NoSuchElementException> { fixture.session.storeSession.load(firstId) }
                assertFailsWith<NoSuchElementException> { fixture.session.storeSession.load(messageId) }

                val retriedId = fixture.session.put(original)
                assertEquals(firstId, retriedId)
                fixture.session.commit()
                retriedId to registry
            }
        }

        MVStoreByteStore(file).use { store ->
            testClasses(store, registry).use { fixture ->
                val restored = fixture.session.get(id, Envelope::class)
                assertEquals(original, restored)
                assertSame(restored.first, restored.second)
            }
        }
    }

    data class Envelope(val first: Message, val second: Message)
    data class Message(val text: String)
    data class Receipt(val number: Int)
    data class VersionedReceipt(val number: Int, val note: String = "")
    data class VersionedEnvelope(val receipt: VersionedReceipt)
    data class NestedReceipts(val values: ArrayList<ArrayList<Receipt?>>)
    data class TripleBox<A, B, C>(val first: A, val second: ArrayList<B?>, val third: C)
    open class GenericBase<A, B>
    data class Swapped<X, Y>(val x: X, val y: Y) : GenericBase<Y, X>()
    data class NestedFixed<T>(val items: ArrayList<T>) : GenericBase<String, ArrayList<T>>()
    data class PolymorphicGenerics(
        val inline: GenericBase<String, Receipt>,
        val reference: GenericBase<String, ArrayList<Receipt>>,
    )
    data class UnboundSubtype<X, Y>(val x: X, val y: Y) : GenericBase<X, String>()
    data class UnboundHolder(val value: GenericBase<String, String>)
}
