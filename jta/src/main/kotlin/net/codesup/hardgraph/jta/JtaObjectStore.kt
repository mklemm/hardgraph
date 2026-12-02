/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.jta

import io.github.oshai.kotlinlogging.KotlinLogging
import jakarta.transaction.Status
import jakarta.transaction.Synchronization
import jakarta.transaction.Transaction
import jakarta.transaction.TransactionManager
import jakarta.transaction.TransactionSynchronizationRegistry
import net.codesup.hardgraph.core.store.ByteStore
import net.codesup.hardgraph.core.store.ObjectStore
import net.codesup.hardgraph.core.SessionAccess
import net.codesup.hardgraph.core.store.StoredType
import java.util.UUID
import net.codesup.hardgraph.core.store.IndexKey
import net.codesup.hardgraph.core.meta.TypeRef
import net.codesup.hardgraph.core.store.VersionId
import javax.transaction.xa.XAResource
import kotlin.reflect.KClass

private val logger = KotlinLogging.logger("net.codesup.hardgraph.jta")

/**
 * Binds Hardgraph sessions to an ambient Jakarta transaction. Recoverable stores also support two-phase completion.
 * @param wrapResource Optional container adapter supplying resource metadata such as a stable recovery name.
 * The first access binds the byte store to its class and codec registries for this transaction.
 */
class JtaObjectStore @JvmOverloads constructor(
    private val service: ObjectStore,
    private val transactionManager: TransactionManager,
    private val transactionRegistry: TransactionSynchronizationRegistry,
    private val wrapResource: ((XAResource) -> XAResource)? = null,
) {
    private class SessionKey(private val store: ByteStore) {
        override fun equals(other: Any?): Boolean = other is SessionKey && store === other.store
        override fun hashCode(): Int = System.identityHashCode(store)
    }

    private class EnlistedSession(val owner: ObjectStore, val session: JtaSession)

    private val sessionKey = SessionKey(service.byteStore)

    /** A reusable facade suitable for a CDI producer. Each operation uses the caller's transaction. */
    fun sessionResource(): JtaSession = object : ForwardingSession() {
        override val isRollbackOnly: Boolean get() = transactionRegistry.rollbackOnly
        override fun setRollbackOnly() = transactionRegistry.setRollbackOnly()
        override fun <T> access(action: (SessionAccess) -> T): T = action(currentSession())
        override fun <T> invoke(block: SessionAccess.() -> T): T = currentSession()(block)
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

        val serverSession = service.session()
        val resource = EnlistedResource(service.byteStore, serverSession)
        val managed = object : ForwardingSession() {
            private fun checkOwner() {
                check(transactionRegistry.transactionKey == transactionKey) { "The owning JTA transaction must be active" }
            }

            override val isRollbackOnly: Boolean
                get() {
                    checkOwner()
                    return transactionRegistry.rollbackOnly
                }

            override fun setRollbackOnly() {
                checkOwner()
                transactionRegistry.setRollbackOnly()
            }

            private fun checkActive() {
                checkOwner()
                check(transactionRegistry.transactionStatus == Status.STATUS_ACTIVE) {
                    "The owning JTA transaction must be active"
                }
            }

            override fun <T> invoke(block: SessionAccess.() -> T): T {
                checkActive()
                try {
                    return block()
                } catch (failure: Throwable) {
                    if (!serverSession.isRollbackOnly) logger.error(failure) { "JTA session block failed" }
                    runCatching { transaction.setRollbackOnly() }.exceptionOrNull()?.let(failure::addSuppressed)
                    throw failure
                }
            }

            override fun <T> access(action: (SessionAccess) -> T): T {
                checkActive()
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
                override fun beforeCompletion() {
                    // A lazy getter can fail after the session call that returned its owner.
                    if (serverSession.isRollbackOnly) transaction.setRollbackOnly()
                }
                override fun afterCompletion(status: Int) = resource.close()
            })
            check(transaction.enlistResource(wrapResource?.invoke(resource) ?: resource)) { "JTA transaction refused the Hardgraph resource" }
            transactionRegistry.putResource(sessionKey, EnlistedSession(service, managed))
        } catch (failure: Exception) {
            logger.error(failure) { "Could not enlist Hardgraph in the JTA transaction" }
            runCatching { transaction.setRollbackOnly() }.exceptionOrNull()?.let(failure::addSuppressed)
            runCatching { resource.close() }.exceptionOrNull()?.let(failure::addSuppressed)
            throw failure
        }
        return managed
    }

    /** Routes each data operation through the transaction checks of the receiving facade. */
    private abstract class ForwardingSession : JtaSession {
        protected abstract fun <T> access(action: (SessionAccess) -> T): T

        override fun lookupIndex(name: String, key: IndexKey) = access { it.lookupIndex(name, key) }
        override fun latestId(objectId: UUID) = access { it.latestId(objectId) }
        override fun <T : Any> getLatest(objectId: UUID, type: KClass<T>) = access { it.getLatest(objectId, type) }
        override fun <T : Any> get(id: VersionId, type: KClass<T>) = access { it.get(id, type) }
        override fun <T : Any> find(id: VersionId, kClass: KClass<T>) = access { it.find(id, kClass) }
        override fun <T : Any> query(predicate: (StoredType, VersionId, T) -> Boolean) = access { it.query(predicate) }
        override fun <T : Any> findAll(type: StoredType) = access { it.findAll<T>(type) }
        override fun <T : Any> findAllByLayout(layoutId: VersionId) = access { it.findAllByLayout<T>(layoutId) }
        override fun <T : Any> put(value: T, topLevel: Boolean) = access { it.put(value, topLevel) }
        override fun <T : Any> put(value: T, type: TypeRef<T>, topLevel: Boolean) = access { it.put(value, type, topLevel) }
        override fun <T : Any> putMerged(base: VersionId, value: T, topLevel: Boolean) =
            access { it.putMerged(base, value, topLevel) }
        override fun <T : Any> putIfCurrent(expected: VersionId, value: T, topLevel: Boolean) =
            access { it.putIfCurrent(expected, value, topLevel) }
        override fun <T : Any> put(id: UUID, value: T, topLevel: Boolean) = access { it.put(id, value, topLevel) }
        override fun <T : Any> get(id: UUID, kClass: KClass<T>): T = access { it.get(id, kClass) }
        override fun <T : Any> find(id: UUID, kClass: KClass<T>): T? = access { it.find(id, kClass) }
        override fun <T : Any> put(id: VersionId, value: T, topLevel: Boolean) = access { it.put(id, value, topLevel) }
        override fun pin(id: VersionId) = access { it.pin(id) }
        override fun unpin(id: VersionId) = access { it.unpin(id) }
        override fun isPinned(id: VersionId) = access { it.isPinned(id) }
        override fun delete(id: VersionId) = access { it.delete(id) }
        override fun <T : Any> delete(value: T) = access { it.delete(value) }
    }
}
