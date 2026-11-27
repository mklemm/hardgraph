/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.jta

import jakarta.transaction.Status
import jakarta.transaction.Synchronization
import jakarta.transaction.Transaction
import jakarta.transaction.TransactionManager
import jakarta.transaction.TransactionSynchronizationRegistry
import net.codesup.hardgraph.objectio.store.ByteStore
import net.codesup.hardgraph.objectio.store.ObjectStore
import net.codesup.hardgraph.objectio.store.ServerSession
import java.util.UUID
import net.codesup.hardgraph.objectio.store.IndexKey
import net.codesup.hardgraph.objectio.meta.TypeRef
import net.codesup.hardgraph.objectio.store.VersionId
import kotlin.reflect.KClass

/**
 * Binds Hardgraph sessions to an ambient Jakarta transaction. Use Hardgraph as the
 * single enlisted resource with a transaction manager that supports one-phase commit.
 * The first access binds the byte store to its class and codec registries for this transaction.
 */
class JtaObjectStore(
    private val service: ObjectStore,
    private val transactionManager: TransactionManager,
    private val transactionRegistry: TransactionSynchronizationRegistry,
) {
    private class SessionKey(private val store: ByteStore) {
        override fun equals(other: Any?): Boolean = other is SessionKey && store === other.store
        override fun hashCode(): Int = System.identityHashCode(store)
    }

    private class EnlistedSession(val owner: ObjectStore, val session: JtaSession)

    private val sessionKey = SessionKey(service.byteStore)

    /** A reusable facade suitable for a CDI producer. Each operation uses the caller's transaction. */
    fun sessionResource(): JtaSession = object : JtaSession {
        override fun lookupIndex(name: String, key: IndexKey) = currentSession().lookupIndex(name, key)
        override fun <T : Any> put(value: T, topLevel: Boolean): VersionId = currentSession().put(value, topLevel)
        override fun <T : Any> put(value: T, type: TypeRef<T>, topLevel: Boolean): VersionId = currentSession().put(value, type, topLevel)
        override fun <T : Any> get(id: VersionId, type: KClass<T>): T = currentSession().get(id, type)
        override fun delete(id: VersionId) = currentSession().delete(id)
        override fun pin(id: VersionId): Boolean = currentSession().pin(id)
        override fun unpin(id: VersionId): Boolean = currentSession().unpin(id)
        override fun isPinned(id: VersionId): Boolean = currentSession().isPinned(id)
        override fun <T : Any> put(id: VersionId, value: T, topLevel: Boolean): VersionId = currentSession().put(id, value, topLevel)
        override fun <T : Any> getLatest(objectId: UUID, type: KClass<T>): T = currentSession().getLatest(objectId, type)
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
        val enlisted = transactionRegistry.getResource(sessionKey) as EnlistedSession?
        if (enlisted != null) {
            check(enlisted.owner.classRegistry === service.classRegistry &&
                enlisted.owner.codecRegistry === service.codecRegistry) {
                "This byte store is already enlisted with a different runtime model in the current JTA transaction"
            }
            return enlisted.session
        }

        val resource = OnePhaseResource(service.byteStore, service.session())
        val managed = object : JtaSession {
            override fun lookupIndex(name: String, key: IndexKey) = access { it.lookupIndex(name, key) }
            override fun <T : Any> put(value: T, topLevel: Boolean): VersionId = access { it.put(value, topLevel) }
            override fun <T : Any> put(value: T, type: TypeRef<T>, topLevel: Boolean): VersionId = access { it.put(value, type, topLevel) }
            override fun <T : Any> get(id: VersionId, type: KClass<T>): T = access { it.get(id, type) }
            override fun delete(id: VersionId) = access { it.delete(id) }
            override fun pin(id: VersionId): Boolean = access { it.pin(id) }
            override fun unpin(id: VersionId): Boolean = access { it.unpin(id) }
            override fun isPinned(id: VersionId): Boolean = access { it.isPinned(id) }
            override fun <T : Any> put(id: VersionId, value: T, topLevel: Boolean): VersionId = access { it.put(id, value, topLevel) }
            override fun <T : Any> getLatest(objectId: UUID, type: KClass<T>): T = access { it.getLatest(objectId, type) }

            private fun <T> access(action: (ServerSession) -> T): T {
                check(transactionRegistry.transactionKey == transactionKey &&
                    transactionRegistry.transactionStatus == Status.STATUS_ACTIVE) {
                    "The owning JTA transaction must be active"
                }
                return resource.access { session ->
                    try {
                        action(session)
                    } finally {
                        if (session.storeSession.rollbackOnly.isMarked) transaction.setRollbackOnly()
                    }
                }
            }
        }

        try {
            transactionRegistry.registerInterposedSynchronization(object : Synchronization {
                override fun beforeCompletion() = Unit
                override fun afterCompletion(status: Int) = resource.close()
            })
            check(transaction.enlistResource(resource)) { "JTA transaction refused the Hardgraph resource" }
            transactionRegistry.putResource(sessionKey, EnlistedSession(service, managed))
        } catch (failure: Exception) {
            runCatching { transaction.setRollbackOnly() }.exceptionOrNull()?.let(failure::addSuppressed)
            runCatching { resource.close() }.exceptionOrNull()?.let(failure::addSuppressed)
            throw failure
        }
        return managed
    }
}
