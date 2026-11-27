/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio

import net.codesup.hardgraph.objectio.meta.TypeRef
import net.codesup.hardgraph.objectio.store.VersionId
import java.util.UUID
import net.codesup.hardgraph.objectio.store.IndexKey
import net.codesup.hardgraph.objectio.store.StorePartition
import net.codesup.hardgraph.objectio.store.StoredType
import kotlin.reflect.KClass

/**
 * Provides transactional access to an object graph. Read exact revisions by ID or resolve a
 * history to its latest visible revision.
 *
 * @author Mirko Klemm 2026-11-23
 *
 */
interface Session: AutoCloseable {
    /** Finds exact revisions matching a canonical key in a named secondary index. */
    fun lookupIndex(name: String, key: IndexKey): List<VersionId>
    fun latestId(objectId: UUID): VersionId?
    fun <T : Any> getLatest(objectId: UUID, kClass: KClass<T>): T =
        get(latestId(objectId) ?: throw NoSuchElementException("No stored versions for object $objectId"), kClass)

    fun commit()
    fun rollback()
    fun <T:Any> find(id: VersionId, kClass: KClass<T>): T?
    fun <T:Any> get(id: VersionId, kClass: KClass<T>): T
    fun <T: Any> query(predicate: (StoredType, VersionId, T) -> Boolean): List<Pair<VersionId,T>>
    /** Finds records whose layout revision and all stored type arguments match. */
    fun <T : Any> findAll(type: StoredType): List<Pair<VersionId, T>>

    /** Finds records of a layout revision across all generic instantiations. */
    fun <T : Any> findAllByLayout(layoutId: VersionId): List<Pair<VersionId, T>>
    /** Writes a revision and optionally pins it as a root. An existing pin is preserved. */
    fun <T : Any> put(value: T, topLevel: Boolean = true): VersionId
    /** Writes using the supplied class layout and concrete type arguments, optionally pinning the revision. */
    fun <T : Any> put(value: T, type: TypeRef<T>, topLevel: Boolean = true): VersionId
    fun <T : Any> put(id: VersionId, value: T, topLevel: Boolean = true): VersionId

    /** Pins an existing revision. Returns whether its root status changed. */
    fun pin(id: VersionId): Boolean

    /** Releases a root pin. Returns whether its root status changed. */
    fun unpin(id: VersionId): Boolean

    /** Throws [NoSuchElementException] if the revision is absent. */
    fun isPinned(id: VersionId): Boolean
    /** Releases the root pin and collects this revision and descendants with no remaining hard references. */
    fun delete(id: VersionId)
    fun <T:Any> delete(value: T)
}

inline fun <reified T:Any> Session.find(id: VersionId): T? = find(id, T::class)
inline fun <reified T:Any> Session.get(id: VersionId): T = get(id, T::class)
