/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.api

import net.codesup.hardgraph.api.meta.TypeRef
import net.codesup.hardgraph.api.store.VersionId
import java.util.UUID
import net.codesup.hardgraph.api.store.IndexKey
import net.codesup.hardgraph.api.store.StorePartition
import net.codesup.hardgraph.api.store.StoredType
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
    /** Returns the greatest visible revision ID in the history of [objectId], or null for an empty history. */
    fun latestId(objectId: UUID): VersionId?
    /** Loads the latest visible revision as [kClass]. Throws [NoSuchElementException] if the history is empty. */
    fun <T : Any> getLatest(objectId: UUID, kClass: KClass<T>): T =
        get(latestId(objectId) ?: throw NoSuchElementException("No stored versions for object $objectId"), kClass)

    /** Commits pending graph and metadata changes together. A rollback-only transaction rejects the commit. */
    fun commit()
    /** Discards all pending changes in this transaction. */
    fun rollback()
    /** Loads the exact revision as [kClass], returning null if [id] is absent. */
    fun <T:Any> find(id: VersionId, kClass: KClass<T>): T?
    /** Loads the exact revision as [kClass]. Throws [NoSuchElementException] if a required record is missing. */
    fun <T:Any> get(id: VersionId, kClass: KClass<T>): T
    /**
     * Scans the partition, decodes each record and returns the IDs and values accepted by [predicate]. Use
     * a [T] that can receive every scanned value.
     */
    fun <T: Any> query(predicate: (StoredType, VersionId, T) -> Boolean): List<Pair<VersionId,T>>
    /** Finds records whose layout revision and all stored type arguments match. */
    fun <T : Any> findAll(type: StoredType): List<Pair<VersionId, T>>

    /** Finds records of a layout revision across all generic instantiations. */
    fun <T : Any> findAllByLayout(layoutId: VersionId): List<Pair<VersionId, T>>
    /** Writes a revision and optionally pins it as a root. An existing pin is preserved. */
    fun <T : Any> put(value: T, topLevel: Boolean = true): VersionId
    /** Writes using the supplied class layout and concrete type arguments, optionally pinning the revision. */
    fun <T : Any> put(value: T, type: TypeRef<T>, topLevel: Boolean = true): VersionId
    /** Writes [value] under the explicit revision [id]. Setting [topLevel] pins this revision as a root. */
    fun <T : Any> put(id: VersionId, value: T, topLevel: Boolean = true): VersionId

    /** Pins an existing revision. Returns whether its root status changed. */
    fun pin(id: VersionId): Boolean

    /** Releases a root pin. Returns whether its root status changed. */
    fun unpin(id: VersionId): Boolean

    /** Returns whether [id] is pinned as a root. Throws [NoSuchElementException] if the revision is absent. */
    fun isPinned(id: VersionId): Boolean
    /** Releases the root pin and collects this revision and descendants with no remaining hard references. */
    fun delete(id: VersionId)
    /**
     * Obtains the revision ID from the identity manager for [value] and deletes it under the same rules as
     * deletion by ID.
     */
    fun <T:Any> delete(value: T)
}

/** Looks up the exact revision as [T], returning null if [id] is absent. */
inline fun <reified T:Any> Session.find(id: VersionId): T? = find(id, T::class)
/** Loads the exact revision as [T]. Throws [NoSuchElementException] if a required record is missing. */
inline fun <reified T:Any> Session.get(id: VersionId): T = get(id, T::class)
