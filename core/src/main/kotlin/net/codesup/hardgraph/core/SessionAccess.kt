/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core

import net.codesup.hardgraph.core.meta.TypeRef
import net.codesup.hardgraph.core.meta.Identifiable
import net.codesup.hardgraph.core.meta.RevisionIdentifiable
import net.codesup.hardgraph.core.store.VersionId
import java.util.UUID
import net.codesup.hardgraph.core.store.IndexKey
import net.codesup.hardgraph.core.store.StoredType
import kotlin.reflect.KClass

/**
 * Reads and writes objects in an existing transaction. Pass this interface to operations
 * that participate in the caller’s transaction and leave completion to its owner.
 */
interface SessionAccess {
    /** Whether the current transaction is marked for rollback, including by another JTA participant. */
    val isRollbackOnly: Boolean

    /**
     * Requests rollback of the entire current transaction when its owner completes it.
     * The block may return a normal result. Repeated requests have the same effect.
     */
    fun setRollbackOnly()

    /** Finds exact revisions matching a canonical key in a named secondary index. */
    fun lookupIndex(name: String, key: IndexKey): List<VersionId>
    /** Returns the greatest visible revision ID in the history of [objectId], or null for an empty history. */
    fun latestId(objectId: UUID): VersionId?
    /** Loads the latest visible revision as [kClass]. Throws [NoSuchElementException] if the history is empty. */
    fun <T : Any> getLatest(objectId: UUID, kClass: KClass<T>): T =
        get(latestId(objectId) ?: throw NoSuchElementException("No stored versions for object $objectId"), kClass)

    /** Reads the latest visible revision of the object history. */
    fun <T : Any> get(id: UUID, kClass: KClass<T>): T = getLatest(id, kClass)

    /** Finds the latest visible revision, or returns null for an empty history. */
    fun <T : Any> find(id: UUID, kClass: KClass<T>): T? = latestId(id)?.let { find(it, kClass) }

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

    /** Appends after the latest visible revision, or starts a new object history. */
    fun <T : Any> put(id: UUID, value: T, topLevel: Boolean = true): VersionId {
        require(value !is RevisionIdentifiable) { "Use an exact VersionId when writing a RevisionIdentifiable value" }
        return put(latestId(id)?.next() ?: VersionId(id), value, topLevel)
    }

    /** Appends a revision for an instance whose ID identifies its object history. */
    fun put(value: Identifiable, topLevel: Boolean = true): VersionId = put(value.id, value, topLevel)

    /** Appends only if [expected] is still the head when the transaction commits. */
    fun <T : Any> putIfCurrent(expected: VersionId, value: T, topLevel: Boolean = true): VersionId =
        throw UnsupportedOperationException("Checked revision writes are unavailable in this session")

    /** Merges edits based on [base] with the visible head, then appends using a checked write. */
    fun <T : Any> putMerged(base: VersionId, value: T, topLevel: Boolean = true): VersionId =
        throw UnsupportedOperationException("Revision merging is unavailable in this session")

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
inline fun <reified T:Any> SessionAccess.find(id: VersionId): T? = find(id, T::class)
/** Loads the exact revision as [T]. Throws [NoSuchElementException] if a required record is missing. */
inline fun <reified T:Any> SessionAccess.get(id: VersionId): T = get(id, T::class)

/** Reads the latest visible revision as [T]. */
inline fun <reified T : Any> SessionAccess.get(id: UUID): T = get(id, T::class)

/** Finds the latest visible revision as [T]. */
inline fun <reified T : Any> SessionAccess.find(id: UUID): T? = find(id, T::class)
