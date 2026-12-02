/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.mvstore

import java.nio.file.Path
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import net.codesup.hardgraph.core.meta.ClassRegistryBuilder
import net.codesup.hardgraph.core.meta.TypeRef
import net.codesup.hardgraph.core.store.ByteStore
import net.codesup.hardgraph.core.store.ByteStoreSession
import net.codesup.hardgraph.core.store.SchemaPublicationMode.Explicit
import net.codesup.hardgraph.core.store.StorePartition
import net.codesup.hardgraph.core.store.StoredObject
import net.codesup.hardgraph.core.store.VersionId
import net.codesup.hardgraph.core.store.objectStore
import net.codesup.hardgraph.core.store.readSchema
import net.codesup.hardgraph.mvstore.MVStoreByteStoreTest.DetailedReceipt
import net.codesup.hardgraph.mvstore.MVStoreByteStoreTest.Message
import net.codesup.hardgraph.mvstore.MVStoreByteStoreTest.OptionalReceipt
import net.codesup.hardgraph.mvstore.MVStoreByteStoreTest.Receipt
import net.codesup.hardgraph.mvstore.MVStoreByteStoreTest.ReceiptList
import net.codesup.hardgraph.mvstore.MVStoreByteStoreTest.Status
import net.codesup.hardgraph.mvstore.MVStoreByteStoreTest.TextDetail
import net.codesup.hardgraph.mvstore.MVStoreByteStoreTest.VersionedEnvelope
import net.codesup.hardgraph.mvstore.MVStoreByteStoreTest.VersionedReceipt
import org.junit.jupiter.api.io.TempDir

/** Exercises explicit and automatic layout publication, competing publishers and commit visibility. */
class SchemaPublicationTest {
    @TempDir
    lateinit var directory: Path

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
            assertFalse(names.any { it.startsWith("java.awt.") || it.startsWith("kotlin.reflect.") })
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
    fun bootstrapTypesAreAvailableButOnlyReachableLayoutsArePublished() {
        MVStoreByteStore(directory.resolve("bootstrap-roots.mv")).use { bytes ->
            val empty = bytes.objectStore()
            empty.publishSchema()
            assertTrue(bytes.readSchema().classLayouts.isEmpty())

            val store = bytes.objectStore { referenceClass<ClassLiteral>() }
            store.publishSchema()
            val schema = bytes.readSchema()
            assertEquals(null, schema.latest(java.awt.RenderingHints::class.java.name))
            assertContains(schema.classLayouts.map { it.layout.className }, kotlin.reflect.KClass::class.java.name)

            // Automatic writes still use a preconfigured scalar without a DSL registration.
            val id = store.session().use { session -> session.put(java.time.Year.of(2026)).also { session.commit() } }
            assertEquals(store.classRegistry.layoutFor(java.time.Year::class).id,
                bytes.readSchema().latest(java.time.Year::class.java.name)?.id)
            store.session().use { assertEquals(java.time.Year.of(2026), it.get(id, java.time.Year::class)) }
        }
    }

    data class ClassLiteral(val type: kotlin.reflect.KClass<*>)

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

    @Test
    fun explicitPublicationRequiresAnApplicationRootForARuntimeOnlyArrayList() {
        val path = directory.resolve("explicit-inline.mv")
        val graph = ReceiptList(arrayListOf(Receipt(3)))
        val id = MVStoreByteStore(path).use { bytes ->
            val declared = bytes.objectStore(Explicit) { referenceClass<ReceiptList>() }
            declared.publishSchema()
            assertEquals(null, bytes.readSchema().latest(ArrayList::class.java.name))
            declared.session().use { session ->
                assertFailsWith<IllegalStateException> { session.put(graph) }
                assertFailsWith<IllegalStateException> { session.commit() }
            }
            val store = bytes.objectStore(Explicit) {
                referenceClass<ReceiptList>()
                type(ArrayList::class) {}
            }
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
            bytes.objectStore(Explicit) { type(ArrayList::class) {} }.publishSchema()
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
}
