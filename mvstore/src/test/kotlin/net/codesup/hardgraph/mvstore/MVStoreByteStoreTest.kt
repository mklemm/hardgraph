/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.mvstore

import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import jdk.jfr.Recording
import jdk.jfr.consumer.RecordingFile
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import net.codesup.hardgraph.core.store.StorePartition
import net.codesup.hardgraph.core.store.StoredType
import net.codesup.hardgraph.core.store.VersionId
import net.codesup.hardgraph.core.store.readSchema
import org.h2.mvstore.MVStore
import org.h2.mvstore.tx.TransactionStore
import org.h2.mvstore.type.ByteArrayDataType
import org.junit.jupiter.api.io.TempDir

/** Exercises MVStore configuration, partition access, session isolation, shutdown and recovery. */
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
            val store = if (force) MVStoreByteStore(file) else MVStoreByteStoreFactory().open(file, mapOf("forceOnCommit" to "false"))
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

    // These JVM class names are persisted by the schema and reopen fixtures.
    data class ReceiptList(val receipts: List<Receipt>)
    interface Detail
    data class TextDetail(val text: String) : Detail
    data class DetailedReceipt(val detail: Detail)
    data class OptionalReceipt(val receipt: VersionedReceipt?)
    enum class Status { Waiting, Done }
    data class StatusReport(val groups: Map<String, List<Status?>>)
    data class IncompatibleReceipt(val number: String)
    data class VersionedLinks(val hard: Message, val soft: Message)
    data class GraphRoot(val left: GraphBranch, val right: GraphBranch, val direct: Message)
    data class GraphBranch(val leaf: Message)
    data class ReceiptBox<T>(val value: T)
    data class BoxPair(val numbers: ReceiptBox<ArrayList<Int>>, val words: ReceiptBox<ArrayList<String>>)
    data class ReceiptLinks(val hard: ReceiptBox<VersionedReceipt>, val soft: VersionedReceipt)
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
