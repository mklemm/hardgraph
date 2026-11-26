/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.store

import net.codesup.hardgraph.objectio.meta.persistent.RegistryMetadata
import java.util.UUID
import net.codesup.hardgraph.objectio.Session
import net.codesup.hardgraph.objectio.codecs.CodecContext
import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.TypeRef
import net.codesup.hardgraph.objectio.meta.storedObjectClass
import kotlin.reflect.KClass
import kotlin.reflect.full.cast

/**
 * Reads and writes object revisions in one byte-store transaction and commits pending schema
 * revisions with the object records.
 */
class ServerSession internal constructor(
    val service: ObjectStore,
    val codecContext: CodecContext,
    val storeSession: ByteStoreSession
) :
    Session {
    override fun commit() {
        storeSession.rollbackOnly.checkCommit(::rollback)
        synchronized(service.byteStore) {
            val pending = codecContext.schemaChanges.revisions
            if (pending.isNotEmpty()) {
                val current = service.byteStore.session().use { RegistryMetadata(it).load().currentLayouts() }
                for (version in pending) {
                    val name = version.layout.className
                    val existing = current[name]
                    check(existing == null || existing == version || existing.id == version.previousVersion?.id) {
                        "Layout ID for $name changed since the registry was opened"
                    }
                }
                try {
                    for (version in pending) {
                        if (current[version.layout.className] != version) codecContext.writeLayout(version)
                    }
                } catch (failure: Throwable) {
                    runCatching { rollback() }.exceptionOrNull()?.let(failure::addSuppressed)
                    throw failure
                }
            }
            storeSession.commit()
            codecContext.schemaChanges.clear()
            codecContext.readCache.clear()
        }
    }

    override fun latestId(objectId: UUID): VersionId? = storeSession.latestId(objectId, codecContext.partition)

    override fun <T : Any> put(id: VersionId, value: T, topLevel: Boolean): VersionId =
        codecContext.store(id, value).also { pinRoot(it, topLevel) }

    private fun pinRoot(id: VersionId, topLevel: Boolean) {
        if (topLevel) storeSession.rollbackOnly.graphWrite { pin(id) }
    }

    override fun pin(id: VersionId): Boolean = storeSession.setPinned(id, true, codecContext.partition)

    override fun unpin(id: VersionId): Boolean = storeSession.setPinned(id, false, codecContext.partition)

    override fun isPinned(id: VersionId): Boolean = storeSession.isPinned(id, codecContext.partition)

    override fun rollback() {
        try {
            storeSession.rollback()
        } finally {
            codecContext.readCache.clear()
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

    override fun close() {
        try {
            storeSession.close()
        } finally {
            codecContext.schemaChanges.clear()
            codecContext.readCache.clear()
        }
    }

}
