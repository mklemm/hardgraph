/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.jta

import com.arjuna.ats.internal.jta.transaction.arjunacore.TransactionSynchronizationRegistryImple
import jakarta.transaction.Status
import jakarta.transaction.RollbackException
import net.codesup.hardgraph.core.SessionAccess
import net.codesup.hardgraph.core.meta.ProviderId
import net.codesup.hardgraph.core.store.IndexKey
import net.codesup.hardgraph.core.store.ByteStore
import net.codesup.hardgraph.core.store.objectStore
import net.codesup.hardgraph.mvstore.MVStoreByteStore
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import net.codesup.hardgraph.core.store.PreparedBranchId
import javax.transaction.xa.XAException
import javax.transaction.xa.XAResource
import javax.transaction.xa.Xid
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertSame

/**
 * Exercises coordinator-driven completion, rollback, and session reuse for enlisted Hardgraph
 * transactions.
 */
class JtaByteStoreTest {
    @TempDir
    lateinit var directory: Path

    private val manager = com.arjuna.ats.jta.TransactionManager.transactionManager()
    private val registry = TransactionSynchronizationRegistryImple()

    @AfterTest
    fun endUnfinishedTransaction() {
        if (manager.status != Status.STATUS_NO_TRANSACTION) manager.rollback()
    }

    @Test
    fun businessRollbackRequestWorksWithEitherOwner() {
        MVStoreByteStore(directory.resolve("business-veto.mv")).use { bytes ->
            val provider = ProviderId("receipt.number")
            val key = IndexKey.text("42")
            val store = bytes.objectStore {
                referenceClass<Receipt>()
                indexProvider(provider, Receipt::class, ProviderId("decimal")) { listOf(key) }
            }
            store.createIndex("numbers", provider)

            fun SessionAccess.rejectReceipt() = put(Receipt(42)).also { id ->
                assertContains(lookupIndex("numbers", key), id)
                assertFalse(isRollbackOnly)
                setRollbackOnly()
                assertTrue(isRollbackOnly)
                setRollbackOnly()
            }

            val local = store.session().invoke { rejectReceipt() }
            val manual = store.session().use {
                val id = it.rejectReceipt()
                assertFailsWith<IllegalStateException> { it.commit() }
                id
            }
            val facade = JtaObjectStore(store, manager, registry).sessionResource()
            assertFailsWith<IllegalStateException> { facade.setRollbackOnly() }
            manager.begin()
            val managed = facade { rejectReceipt() }
            facade.setRollbackOnly()
            assertEquals(Status.STATUS_MARKED_ROLLBACK, manager.status)
            assertFailsWith<RollbackException> { manager.commit() }

            store.session().invoke {
                for (id in listOf(local, manual, managed)) assertEquals(null, find(id, Receipt::class))
                assertEquals(emptyList(), lookupIndex("numbers", key))
            }
        }
    }

    @Test
    fun rollbackRequestPreservesCaughtWriteFailure() {
        MVStoreByteStore(directory.resolve("failed-and-vetoed.mv")).use { bytes ->
            val store = bytes.objectStore { referenceClass<Receipt>() }
            val error = assertFailsWith<IllegalStateException> {
                store.session().invoke {
                    val id = put(Receipt(1))
                    assertFailsWith<IllegalStateException> { put(id, Receipt(2)) }
                    assertTrue(isRollbackOnly)
                    setRollbackOnly()
                }
            }
            assertEquals("Transaction is rollback-only", error.message)
            kotlin.test.assertNotNull(error.cause)
        }
    }

    @Test
    fun rollbackStatusTracksTheOwningJtaTransaction() {
        MVStoreByteStore(directory.resolve("rollback-status.mv")).use { bytes ->
            val jta = JtaObjectStore(bytes.objectStore { referenceClass<Receipt>() }, manager, registry)
            val facade = jta.sessionResource()
            assertFailsWith<IllegalStateException> { facade.isRollbackOnly }

            manager.begin()
            registry.setRollbackOnly()
            assertTrue(facade.isRollbackOnly) // Readable even before Hardgraph enlists.
            manager.rollback()

            manager.begin()
            val bound = jta.currentSession()
            bound {
                assertFalse(isRollbackOnly)
                registry.setRollbackOnly()
                assertTrue(isRollbackOnly)
                assertTrue(facade.isRollbackOnly)
            }
            manager.rollback()

            manager.begin()
            assertFalse(facade.isRollbackOnly)
            assertFailsWith<IllegalStateException> { bound.isRollbackOnly }
            manager.commit()
        }
    }

    @Test
    fun scopesRespectTheOwningTransaction() {
        MVStoreByteStore(directory.resolve("scopes.mv")).use { bytes ->
            val store = bytes.objectStore { referenceClass<Receipt>() }
            val session = JtaObjectStore(store, manager, registry).sessionResource()
            assertFailsWith<IllegalStateException> { session { Unit } }

            manager.begin()
            val committed = session { put(Receipt(1)) }
            manager.commit()

            manager.begin()
            val discarded = session {
                assertEquals(Receipt(1), find(committed, Receipt::class))
                put(Receipt(2))
            }
            // The successful scope still belongs to this transaction.
            manager.rollback()

            manager.begin()
            val pending = session { put(Receipt(3)) }
            assertFailsWith<IllegalArgumentException> {
                session {
                    assertEquals(pending, latestId(pending.objectId))
                    throw IllegalArgumentException("rejected by application")
                }
            }
            assertEquals(Status.STATUS_MARKED_ROLLBACK, manager.status)
            assertFailsWith<RollbackException> { manager.commit() }

            manager.begin()
            val vetoed = session {
                val id = put(Receipt(4))
                registry.setRollbackOnly()
                id
            }
            assertFailsWith<RollbackException> { manager.commit() }

            store.session().invoke {
                assertEquals(null, find(vetoed, Receipt::class))
                assertEquals(Receipt(1), find(committed, Receipt::class))
                assertEquals(null, find(discarded, Receipt::class))
                assertEquals(null, find(pending, Receipt::class))
            }
        }
    }

    @Test
    fun equalityLookupParticipatesInTheAmbientTransaction() {
        MVStoreByteStore(directory.resolve("index.mv")).use { bytes ->
            val provider = ProviderId("receipt.number")
            val store = bytes.objectStore {
                referenceClass<Receipt>()
                indexProvider(provider, Receipt::class, ProviderId("decimal")) {
                    listOf(IndexKey.text(it.number.toString()))
                }
            }
            store.createIndex("numbers", provider)
            val session = JtaObjectStore(store, manager, registry).sessionResource()
            val key = IndexKey.text("42")
            manager.begin()
            val pending = session.put(Receipt(42))
            assertEquals(listOf(pending), session.lookupIndex("numbers", key))
            manager.rollback()
            manager.begin()
            assertEquals(emptyList(), session.lookupIndex("numbers", key))
            val saved = session.put(Receipt(42))
            manager.commit()
            bytes.session().use { assertEquals(listOf(saved), it.lookupIndex("numbers", key)) }
        }
    }

    @Test
    fun coordinatorCommitsObjectAndLayoutTogether() {
        val file = directory.resolve("committed.mv")
        val receipt = Receipt(42)
        val (id, layoutId) = MVStoreByteStore(file).use { store ->
            val service = store.objectStore { referenceClass(Receipt::class) }
            val jta = JtaObjectStore(service, manager, registry)
            assertFailsWith<IllegalStateException> { jta.currentSession() }
            manager.begin()
            val session = jta.currentSession()
            assertSame(session, JtaObjectStore(service, manager, registry).currentSession())
            val id = session.put(receipt)
            assertEquals(receipt, session.get(id, Receipt::class))
            manager.commit()
            assertFailsWith<IllegalStateException> { session.get(id, Receipt::class) }
            id to service.classRegistry.layoutFor(Receipt::class).id
        }

        MVStoreByteStore(file).use { store ->
            val service = store.objectStore()
            assertEquals(layoutId, service.classRegistry.layoutFor(Receipt::class).id)
            service.session().use { assertEquals(receipt, it.get(id, Receipt::class)) }
        }
    }

    @Test
    fun managedRevisionsUseTheEnlistedTransaction() {
        MVStoreByteStore(directory.resolve("managed-revisions.mv")).use { bytes ->
            val service = bytes.objectStore { referenceClass<Receipt>() }
            val session = JtaObjectStore(service, manager, registry).sessionResource()
            val history = java.util.UUID.randomUUID()
            manager.begin()
            val first = session.put(history, Receipt(42))
            val second = session.put(history, Receipt(43))
            assertTrue(first < second)
            assertEquals(Receipt(43), session.get(history, Receipt::class))
            manager.commit()

            manager.begin()
            assertEquals(Receipt(42), session.get(first, Receipt::class))
            assertEquals(Receipt(43), session.get(history, Receipt::class))
            manager.rollback()
        }
    }

    @Test
    fun checkedRevisionConflictRollsBackAtSinglePhaseCommit() {
        MVStoreByteStore(directory.resolve("checked-revisions.mv")).use { bytes ->
            val service = bytes.objectStore { referenceClass<Receipt>() }
            val session = JtaObjectStore(service, manager, registry).sessionResource()
            val history = java.util.UUID.randomUUID()
            val base = service.session { put(history, Receipt(42)) }

            manager.begin()
            val rejected = session.putIfCurrent(base, Receipt(43))
            val pending = manager.suspend()
            val winner = service.session { putIfCurrent(base, Receipt(44)) }

            manager.resume(pending)
            assertFailsWith<jakarta.transaction.RollbackException> { manager.commit() }
            service.session {
                assertEquals(winner, latestId(history))
                assertEquals(Receipt(44), get(history, Receipt::class))
                assertEquals(null, find(rejected, Receipt::class))
            }
        }
    }

    @Test
    fun reusableSessionResourceResolvesTheTransactionForEachCall() {
        MVStoreByteStore(directory.resolve("injected.mv")).use { store ->
            val service = store.objectStore { referenceClass(Receipt::class) }
            val session = JtaObjectStore(service, manager, registry).sessionResource()
            assertFailsWith<IllegalStateException> { session.put(Receipt(0)) }
            manager.begin()
            val firstId = session.put(Receipt(1))
            manager.commit()

            manager.begin()
            assertEquals(Receipt(1), session.get(firstId, Receipt::class))
            val secondId = session.put(Receipt(2))
            manager.rollback()

            manager.begin()
            assertEquals(Receipt(1), session.get(firstId, Receipt::class))
            assertFailsWith<NoSuchElementException> { session.get(secondId, Receipt::class) }
            manager.rollback()
        }
    }

    @Test
    fun firstModelOwnsTheResourceInEitherAccessOrder() {
        val file = directory.resolve("two-models.mv")
        val ids = MVStoreByteStore(file).use { backend ->
            val bytes = object : ByteStore by backend {
                var opened = 0
                override fun session() = backend.session().also { opened++ }
            }
            bytes.objectStore { referenceClass<Receipt>() }.publishSchema()
            val receipts = bytes.objectStore { referenceClass<Receipt>() }
            val extended = bytes.objectStore {
                referenceClass<Receipt>()
                referenceClass<Invoice>()
            }

            listOf(receipts to extended, extended to receipts).mapIndexed { index, (owner, other) ->
                val first = JtaObjectStore(owner, manager, registry)
                val second = JtaObjectStore(other, manager, registry).sessionResource()
                val before = bytes.opened
                manager.begin()
                val session = first.currentSession()
                val receipt = Receipt(index)
                val id = session.put(receipt)
                val error = assertFailsWith<IllegalStateException> { second.get(id, Receipt::class) }
                assertContains(error.message.orEmpty(), "different runtime model")
                assertSame(session, JtaObjectStore(owner, manager, registry).currentSession())
                assertEquals(receipt, session.get(id, Receipt::class))
                assertEquals(before + 1, bytes.opened)
                manager.commit()
                id
            }
        }
        MVStoreByteStore(file).use { bytes ->
            bytes.objectStore().session().use { session ->
                ids.forEachIndexed { index, id -> assertEquals(Receipt(index), session.get(id, Receipt::class)) }
            }
        }
    }

    private data class Invoice(val total: Int)

    @Test
    fun caughtWriteConflictMarksTheAmbientTransactionRollbackOnly() {
        MVStoreByteStore(directory.resolve("rollback-only.mv")).use { bytes ->
            val jta = JtaObjectStore(bytes.objectStore { referenceClass<Receipt>() }, manager, registry)
            manager.begin()
            val session = jta.currentSession()
            val id = session.put(Receipt(1))
            assertFailsWith<IllegalStateException> { session.put(id, Receipt(2)) }
            assertEquals(Status.STATUS_MARKED_ROLLBACK, manager.status)
            assertFailsWith<RollbackException> { manager.commit() }
            bytes.session().use { assertFailsWith<NoSuchElementException> { it.load(id) } }
        }
    }

    @Test
    fun recoveryScanReturnsFullXidAndCanRollBackWithoutAnAmbientTransaction() {
        MVStoreByteStore(directory.resolve("recovery-scan.mv")).use { bytes ->
            val branch = PreparedBranchId(-77, byteArrayOf(0, -1, 17), byteArrayOf(-8))
            val id = bytes.objectStore { referenceClass<Receipt>() }.session().use { session ->
                session.put(Receipt(7)).also { assertTrue(session.prepare(branch)) }
            }
            val resource = bytes.recoveryResource()
            val xid = resource.recover(XAResource.TMSTARTRSCAN).single()
            assertEquals(branch, PreparedBranchId(xid.formatId, xid.globalTransactionId, xid.branchQualifier))
            assertTrue(resource.recover(XAResource.TMNOFLAGS).isEmpty())
            assertTrue(resource.recover(XAResource.TMENDRSCAN).isEmpty())
            assertTrue(resource.isSameRM(bytes.recoveryResource()))
            resource.rollback(xid)
            assertTrue(resource.recover(XAResource.TMSTARTRSCAN or XAResource.TMENDRSCAN).isEmpty())
            assertEquals(XAException.XAER_NOTA, assertFailsWith<XAException> { resource.rollback(xid) }.errorCode)
            bytes.session().use { assertEquals(null, it.probeType(id)) }
        }
    }

    @Test
    fun singleResourceSkipsPrepareAndReadOnlyParticipantRequiresNoPhaseTwo() {
        val calls = mutableListOf<String>()
        fun participant(bytes: ByteStore, name: String): JtaObjectStore =
            JtaObjectStore(bytes.objectStore { referenceClass<Receipt>() }, manager, registry) { resource ->
                object : XAResource by resource {
                    override fun prepare(xid: Xid): Int = resource.prepare(xid).also { calls.add("$name vote $it") }
                    override fun commit(xid: Xid, onePhase: Boolean) {
                        calls.add("$name commit $onePhase")
                        resource.commit(xid, onePhase)
                    }
                }
            }

        MVStoreByteStore(directory.resolve("writer.mv")).use { first ->
            MVStoreByteStore(directory.resolve("reader.mv")).use { second ->
                val writer = participant(first, "writer")
                val reader = participant(second, "reader")
                manager.begin()
                val id = writer.currentSession().put(Receipt(1))
                manager.commit()
                assertEquals(listOf("writer commit true"), calls)
                calls.clear()

                manager.begin()
                val next = writer.currentSession().put(Receipt(2))
                assertEquals(null, reader.currentSession().find(id, Receipt::class))
                manager.commit()
                assertEquals(listOf("reader vote ${XAResource.XA_RDONLY}", "writer vote ${XAResource.XA_OK}",
                    "writer commit false").sorted(), calls.sorted())
                first.objectStore().session().use { assertEquals(Receipt(2), it.get(next, Receipt::class)) }
                assertTrue(first.preparedBranches().isEmpty() && second.preparedBranches().isEmpty())
            }
        }
    }

    @Test
    fun coordinatorRollsBackWhenAResourceCannotPrepare() {
        val firstFile = directory.resolve("first.mv")
        val secondFile = directory.resolve("second.mv")
        val (firstId, secondId) = MVStoreByteStore(firstFile).use { first ->
            MVStoreByteStore(secondFile).use { second ->
                val firstJta = JtaObjectStore(first.objectStore { referenceClass(Receipt::class) }, manager, registry)
                val onePhaseOnly = object : ByteStore by second {}
                val secondJta = JtaObjectStore(onePhaseOnly.objectStore { referenceClass(Receipt::class) }, manager, registry)
                manager.begin()
                val firstId = firstJta.currentSession().put(Receipt(1))
                val secondId = secondJta.currentSession().put(Receipt(2))
                assertFailsWith<RollbackException> { manager.commit() }
                firstId to secondId
            }
        }
        for ((file, id) in listOf(firstFile to firstId, secondFile to secondId)) {
            MVStoreByteStore(file).use { store ->
                store.session().use { assertFailsWith<NoSuchElementException> { it.load(id) } }
            }
        }
    }

    @Test
    fun coordinatorRollsBackObjectAndLayoutTogether() {
        val file = directory.resolve("rolled-back.mv")
        val receipt = Receipt(43)
        val id = MVStoreByteStore(file).use { store ->
            val jta = JtaObjectStore(store.objectStore { referenceClass(Receipt::class) }, manager, registry)
            manager.begin()
            val session = jta.currentSession()
            val id = session.put(receipt)
            assertEquals(receipt, session.get(id, Receipt::class))
            manager.rollback()
            assertFailsWith<IllegalStateException> { session.get(id, Receipt::class) }
            id
        }

        MVStoreByteStore(file).use { store ->
            val service = store.objectStore()
            assertFailsWith<IllegalArgumentException> { service.classRegistry.layoutFor(Receipt::class) }
            service.session().use { session ->
                assertFailsWith<NoSuchElementException> { session.storeSession.load(id) }
            }
        }
    }

    data class Receipt(val number: Int)
}
