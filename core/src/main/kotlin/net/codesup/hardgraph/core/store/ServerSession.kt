/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.store

import io.github.oshai.kotlinlogging.KotlinLogging
import java.util.UUID
import net.codesup.hardgraph.core.Session
import net.codesup.hardgraph.core.SessionAccess
import net.codesup.hardgraph.core.codecs.CodecContext
import net.codesup.hardgraph.core.meta.ClassLayout
import net.codesup.hardgraph.core.meta.TypeRef
import net.codesup.hardgraph.core.meta.storedObjectClass
import net.codesup.hardgraph.core.meta.RevisionIdentifiable
import net.codesup.hardgraph.core.codecs.StoredRevisionMerge
import kotlin.reflect.KClass
import kotlin.reflect.full.cast

private val logger = KotlinLogging.logger("net.codesup.hardgraph.transaction")

/**
 * Reads and writes object revisions in one byte-store transaction and commits pending schema
 * revisions with the object records.
 *
 * @property service Object store that opened this session and owns its model.
 * @property codecContext Codec bindings and graph operations scoped to this session's partition.
 * @property storeSession Underlying transaction shared by typed, metadata and raw record operations.
 */
class ServerSession internal constructor(
    val service: ObjectStore,
    val codecContext: CodecContext,
    val storeSession: ByteStoreSession
) :
    Session {
    override val isRollbackOnly: Boolean get() = storeSession.rollbackOnly.isMarked

    override fun setRollbackOnly() = storeSession.rollbackOnly.request()

    override fun <T> invoke(block: SessionAccess.() -> T): T = use { session ->
        val result = try {
            session.block()
        } catch (failure: Throwable) {
            storeSession.rollbackOnly.mark(failure)
            runCatching { session.rollback() }.exceptionOrNull()?.let(failure::addSuppressed)
            throw failure
        }
        if (storeSession.rollbackOnly.onlyRequested) session.rollback() else session.commit()
        result
    }

    /**
     * Publishes pending layouts within the branch and durably prepares its writes.
     * Returns false for read-only completion. Resolve a prepared branch through [RecoverableByteStore].
     */
    fun prepare(id: PreparedBranchId): Boolean {
        val tx = storeSession as? PreparableByteStoreSession
            ?: throw UnsupportedOperationException("This byte store does not support prepare")
        return use {
            tx.rollbackOnly.checkCommit(::rollback)
            service.publishPendingLayouts(codecContext, tx)
            tx.prepare(id).also { prepared ->
                logger.debug { "Completed session prepare for branch $id (prepared=$prepared)" }
            }
        }
    }

    override fun commit() {
        storeSession.rollbackOnly.checkCommit(::rollback)
        val published = try {
            service.publishPendingLayouts(codecContext, storeSession)
        } catch (failure: Throwable) {
            storeSession.rollbackOnly.mark(failure)
            runCatching { rollback() }.exceptionOrNull()?.let(failure::addSuppressed)
            throw failure
        }
        try {
            storeSession.commit()
        } catch (failure: Throwable) {
            storeSession.rollbackOnly.mark(failure)
            throw failure
        } finally {
            codecContext.closeReads()
        }
        logger.debug { "Committed session ${System.identityHashCode(storeSession)}" }
        service.rememberCommittedLayouts(published)
        codecContext.schemaChanges.clear()
    }

    override fun lookupIndex(name: String, key: IndexKey): List<VersionId> {
        check(codecContext.partition == StorePartition.Objects) { "Secondary indexes cover the objects partition" }
        return storeSession.lookupIndex(name, key)
    }

    override fun latestId(objectId: UUID): VersionId? = storeSession.latestId(objectId, codecContext.partition)

    override fun <T : Any> put(id: UUID, value: T, topLevel: Boolean): VersionId =
        storeSession.rollbackOnly.graphWrite { super<Session>.put(id, value, topLevel) }

    override fun <T : Any> put(id: VersionId, value: T, topLevel: Boolean): VersionId =
        codecContext.store(id, value).also { pinRoot(it, topLevel) }

    override fun <T : Any> putIfCurrent(expected: VersionId, value: T, topLevel: Boolean): VersionId =
        storeSession.rollbackOnly.graphWrite {
            require(value !is RevisionIdentifiable) { "Use an exact VersionId when writing a RevisionIdentifiable value" }
            storeSession.expectObjectHead(expected, codecContext.partition)
            put(expected.next(), value, topLevel)
        }

    override fun <T : Any> putMerged(base: VersionId, value: T, topLevel: Boolean): VersionId =
        storeSession.rollbackOnly.graphWrite {
            require(value !is RevisionIdentifiable) { "Use an exact VersionId when writing a RevisionIdentifiable value" }
            val head = latestId(base.objectId)
                ?: throw RevisionMergeUnavailableException("No visible head for " + base.objectId)
            if (head == base) return@graphWrite putIfCurrent(base, value, topLevel)
            storeSession.expectObjectHead(head, codecContext.partition)
            fun load(id: VersionId): StoredObject = try {
                storeSession.load(id, codecContext.partition)
            } catch (_: NoSuchElementException) {
                throw RevisionMergeUnavailableException("Required revision is unavailable: $id")
            }
            val original = load(base)
            val current = load(head)
            require(base < head) { "Merge base must precede the current head" }
            val merge = StoredRevisionMerge(service.classRegistry, base, head)
            val revision = head.next()
            codecContext.storeMerged(revision, value) { proposed -> merge.merge(original, current, proposed) }
                .also { pinRoot(it, topLevel) }
        }

    private fun pinRoot(id: VersionId, topLevel: Boolean) {
        if (topLevel) storeSession.rollbackOnly.graphWrite { pin(id) }
    }

    override fun pin(id: VersionId): Boolean = storeSession.setPinned(id, true, codecContext.partition)

    override fun unpin(id: VersionId): Boolean = storeSession.setPinned(id, false, codecContext.partition)

    override fun isPinned(id: VersionId): Boolean = storeSession.isPinned(id, codecContext.partition)

    override fun rollback() {
        try {
            storeSession.rollback()
            logger.debug { "Rolled back session ${System.identityHashCode(storeSession)}" }
        } finally {
            codecContext.closeReads()
            codecContext.schemaChanges.clear()
        }
    }

    override fun <T : Any> find(id: VersionId, kClass: KClass<T>): T? {
        return codecContext.find(id, kClass)
    }

    override fun <T : Any> get(id: VersionId, kClass: KClass<T>): T {
        return codecContext.load(id, kClass)
    }

    override fun <T : Any> query(predicate: (StoredType, VersionId, T) -> Boolean): List<Pair<VersionId, T>> {
        return codecContext.query(predicate)
    }

    override fun <T : Any> findAll(type: StoredType): List<Pair<VersionId, T>> {
        return codecContext.findAll(type)
    }

    override fun <T : Any> findAllByLayout(layoutId: VersionId): List<Pair<VersionId, T>> =
        codecContext.findAllByLayout(layoutId)

    override fun <T : Any> put(value: T, topLevel: Boolean): VersionId =
        codecContext.store(value).also { pinRoot(it, topLevel) }

    override fun <T : Any> put(value: T, type: TypeRef<T>, topLevel: Boolean): VersionId =
        codecContext.store(value, type).also { pinRoot(it, topLevel) }

    override fun delete(id: VersionId) {
        storeSession.delete(id, codecContext.partition).forEach(codecContext.readCache::evict)
    }

    override fun <T : Any> delete(value: T) {
        delete(obtainId(service.classRegistry.layoutFor(value.storedObjectClass()), value))
    }

    private fun <T : Any> obtainId(layout: ClassLayout<T>, value: Any): VersionId =
        layout.identityManager.obtainId(layout.kClass.cast(value))

    /** Closes the underlying byte-store session and releases cached object instances. */
    override fun close() {
        try {
            storeSession.close()
        } finally {
            codecContext.schemaChanges.clear()
            codecContext.closeReads()
        }
    }

}
