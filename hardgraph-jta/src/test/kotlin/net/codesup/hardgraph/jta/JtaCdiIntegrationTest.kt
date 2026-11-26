/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.jta

import net.codesup.hardgraph.objectio.store.VersionId
import com.arjuna.ats.jta.cdi.TransactionExtension
import jakarta.enterprise.context.Dependent
import jakarta.enterprise.event.Observes
import jakarta.enterprise.inject.Produces
import jakarta.enterprise.inject.spi.AfterBeanDiscovery
import jakarta.enterprise.inject.spi.Extension
import jakarta.inject.Inject
import jakarta.transaction.TransactionManager
import jakarta.transaction.TransactionSynchronizationRegistry
import jakarta.transaction.Transactional
import net.codesup.hardgraph.objectio.store.ObjectStore
import net.codesup.hardgraph.objectio.store.objectStore
import net.codesup.hardgraph.store.MVStoreByteStore
import org.jboss.weld.environment.se.Weld
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * Verifies that a CDI-managed transactional bean accesses Hardgraph through its ambient JTA
 * transaction.
 */
class JtaCdiIntegrationTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun transactionalBeanCommitsAndRollsBackUsingTheInjectedSession() {
        val file = directory.resolve("cdi.mv")
        val receipt = Receipt(42)
        val (committedId, rolledBackId) = MVStoreByteStore(file).use { store ->
            val service = store.objectStore { referenceClass(Receipt::class) }
            Weld()
                .disableDiscovery()
                .addExtensions(TransactionExtension(), StoreExtension(service))
                .addBeanClasses(SessionProducer::class.java, ReceiptWriter::class.java)
                .initialize().use { container ->
                    val writer = container.select(ReceiptWriter::class.java).get()
                    val committedId = writer.write(receipt)
                    val failure = assertFailsWith<RejectedWrite> { writer.writeAndReject(Receipt(43)) }
                    committedId to failure.id
                }
        }

        MVStoreByteStore(file).use { store ->
            store.objectStore().session().use { session ->
                assertEquals(receipt, session.get(committedId, Receipt::class))
                assertFailsWith<NoSuchElementException> { session.get(rolledBackId, Receipt::class) }
            }
        }
    }

    class StoreExtension(private val service: ObjectStore) : Extension {
        fun registerStore(@Observes event: AfterBeanDiscovery) {
            event.addBean<ObjectStore>()
                .types(ObjectStore::class.java)
                .createWith { service }
        }
    }

    @Dependent
    class SessionProducer {
        @Produces
        fun session(
            service: ObjectStore,
            manager: TransactionManager,
            registry: TransactionSynchronizationRegistry,
        ): JtaSession = JtaObjectStore(service, manager, registry).sessionResource()
    }

    @Dependent
    open class ReceiptWriter @Inject constructor(private val session: JtaSession) {
        @Transactional
        open fun write(receipt: Receipt): VersionId = session.put(receipt)

        @Transactional
        open fun writeAndReject(receipt: Receipt) {
            throw RejectedWrite(session.put(receipt))
        }
    }

    data class Receipt(val number: Int)

    class RejectedWrite(val id: VersionId) : RuntimeException()
}
