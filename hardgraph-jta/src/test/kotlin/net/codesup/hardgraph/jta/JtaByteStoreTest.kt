/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.jta

import com.arjuna.ats.internal.jta.transaction.arjunacore.TransactionSynchronizationRegistryImple
import jakarta.transaction.Status
import jakarta.transaction.RollbackException
import net.codesup.hardgraph.objectio.meta.ProviderId
import net.codesup.hardgraph.objectio.store.IndexKey
import net.codesup.hardgraph.objectio.store.ByteStore
import net.codesup.hardgraph.objectio.store.objectStore
import net.codesup.hardgraph.store.MVStoreByteStore
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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
    fun coordinatorRollsBackWhenTwoResourcesRequirePrepare() {
        val firstFile = directory.resolve("first.mv")
        val secondFile = directory.resolve("second.mv")
        val (firstId, secondId) = MVStoreByteStore(firstFile).use { first ->
            MVStoreByteStore(secondFile).use { second ->
                val firstJta = JtaObjectStore(first.objectStore { referenceClass(Receipt::class) }, manager, registry)
                val secondJta = JtaObjectStore(second.objectStore { referenceClass(Receipt::class) }, manager, registry)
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
