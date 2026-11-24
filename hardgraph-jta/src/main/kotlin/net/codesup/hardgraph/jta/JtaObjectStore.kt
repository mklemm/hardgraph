package net.codesup.hardgraph.jta

import jakarta.transaction.Status
import jakarta.transaction.Synchronization
import jakarta.transaction.Transaction
import jakarta.transaction.TransactionManager
import jakarta.transaction.TransactionSynchronizationRegistry
import net.codesup.hardgraph.objectio.store.ObjectStoreService
import net.codesup.hardgraph.objectio.store.ServerSession
import java.util.UUID
import kotlin.reflect.KClass

/**
 * Binds Hardgraph sessions to an ambient Jakarta transaction. Use Hardgraph as the
 * single enlisted resource with a transaction manager that supports one-phase commit.
 */
class JtaObjectStore(
    private val service: ObjectStoreService,
    private val transactionManager: TransactionManager,
    private val transactionRegistry: TransactionSynchronizationRegistry,
) {
    private data class SessionKey(val store: Any)
    private val sessionKey = SessionKey(service.store)

    /** A reusable facade suitable for a CDI producer. Each operation uses the caller's transaction. */
    fun sessionResource(): JtaSession = object : JtaSession {
        override fun <T : Any> put(value: T): UUID = currentSession().put(value)
        override fun <T : Any> get(id: UUID, type: KClass<T>): T = currentSession().get(id, type)
        override fun delete(id: UUID) = currentSession().delete(id)
    }

    fun currentSession(): JtaSession {
        val transaction = checkNotNull(transactionManager.transaction) { "An active JTA transaction is required" }
        return synchronized(transaction) {
            check(transaction.status == Status.STATUS_ACTIVE) { "An active JTA transaction is required" }
            sessionFor(transaction)
        }
    }

    private fun sessionFor(transaction: Transaction): JtaSession {
        val transactionKey = checkNotNull(transactionRegistry.transactionKey)
        (transactionRegistry.getResource(sessionKey) as JtaSession?)?.let { return it }

        val resource = OnePhaseResource(service.store, service.session())
        val managed = object : JtaSession {
            override fun <T : Any> put(value: T): UUID = access { it.put(value) }
            override fun <T : Any> get(id: UUID, type: KClass<T>): T = access { it.get(id, type) }
            override fun delete(id: UUID) = access { it.delete(id) }

            private fun <T> access(action: (ServerSession) -> T): T {
                check(transactionRegistry.transactionKey == transactionKey &&
                    transactionRegistry.transactionStatus == Status.STATUS_ACTIVE) {
                    "The owning JTA transaction must be active"
                }
                return resource.access(action)
            }
        }

        try {
            transactionRegistry.registerInterposedSynchronization(object : Synchronization {
                override fun beforeCompletion() = Unit
                override fun afterCompletion(status: Int) = resource.close()
            })
            check(transaction.enlistResource(resource)) { "JTA transaction refused the Hardgraph resource" }
            transactionRegistry.putResource(sessionKey, managed)
        } catch (failure: Exception) {
            runCatching { transaction.setRollbackOnly() }.exceptionOrNull()?.let(failure::addSuppressed)
            runCatching { resource.close() }.exceptionOrNull()?.let(failure::addSuppressed)
            throw failure
        }
        return managed
    }
}

/** Object access within the owning JTA transaction. The coordinator owns session completion. */
interface JtaSession {
    fun <T : Any> put(value: T): UUID
    fun <T : Any> get(id: UUID, type: KClass<T>): T
    fun delete(id: UUID)
}
