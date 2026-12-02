/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.store

import java.util.UUID

/**
 * An object store with one pending transaction per instance. Writes are visible to reads
 * on the same instance and remain pending until [commit] or [rollback].
 *
 * @author Mirko Klemm 2026-11-21
 *
 */
interface ByteStoreSession: AutoCloseable {
    /** Active definitions remain stable for this transaction. */
    fun indexes(): List<IndexDefinition> = emptyList()
    /** Lists the distinct canonical keys in the named active index visible to this transaction. */
    fun indexKeys(name: String): List<IndexKey> = throw UnsupportedOperationException("Index key enumeration unavailable")
    /** Returns the exact revisions visible under [key] in the named active index. */
    fun lookupIndex(name: String, key: IndexKey): List<VersionId> = throw NoSuchElementException("Unknown index $name")

    /** Shared by all codec contexts and partitions participating in this transaction. */
    val rollbackOnly: RollbackOnly

    /** Looks up the current schema revision without loading its layout or predecessor chain. */
    fun schemaHead(className: String): VersionId?
    /** Returns the current schema revision for the given layout [history], or null if it has no head. */
    fun schemaHead(history: UUID): VersionId?

    /** Requires this exact history head at commit, atomically with the transaction's writes. */
    fun expectSchemaHead(revision: VersionId, className: String)

    /** Claims the class name and advances its history from [expected] in this transaction.
     * Repeating the current revision is idempotent. A competing head fails the publication.
     */
    fun advanceSchemaHead(className: String, expected: VersionId?, revision: VersionId)

    /**
     * Inserts raw bytes with no outgoing hard references. An existing revision must have the
     * same full type, payload and empty edge list. An identical retry preserves its pin and count.
     */
    fun store(id: VersionId, type: StoredType, value: ByteArray, partition: StorePartition = StorePartition.Objects) =
        insertGraph(mapOf(id to StoredObject(type, value)), partition)

    /** Inserts an immutable revision, retaining each listed hard-reference occurrence only on insertion. */
    fun insert(id: VersionId, type: StoredType, value: ByteArray, partition: StorePartition = StorePartition.Objects,
               hardReferences: List<VersionId> = emptyList()): Boolean

    /** Supplies the complete sets of emitted keys for this revision, including sets with no matches. */
    fun insert(id: VersionId, type: StoredType, value: ByteArray, partition: StorePartition = StorePartition.Objects,
               hardReferences: List<VersionId> = emptyList(), indexKeys: Map<IndexDefinition, Set<IndexKey>>): Boolean {
        require(indexKeys.isEmpty()) { "This backend does not support indexed writes" }
        return insert(id, type, value, partition, hardReferences)
    }

    /**
     * Atomically inserts mutually referencing revisions, then retains the edges of newly inserted
     * rows. Existing revisions must match the supplied type, payload and outgoing edges.
     * Pin status and incoming counts are managed by the store.
     */
    fun insertGraph(records: Map<VersionId, StoredObject>, partition: StorePartition = StorePartition.Objects)

    /** Inserts records, counted edges and their secondary index memberships as a single operation. */
    fun insertGraph(records: Map<VersionId, StoredObject>, partition: StorePartition = StorePartition.Objects,
                    indexKeys: Map<VersionId, Map<IndexDefinition, Set<IndexKey>>>) {
        require(indexKeys.isEmpty()) { "This backend does not support indexed writes" }
        insertGraph(records, partition)
    }

    /** Sets root status on an existing revision and returns whether it changed. */
    fun setPinned(id: VersionId, pinned: Boolean, partition: StorePartition = StorePartition.Objects): Boolean

    /** Returns the root pin of revision [id] in [partition]. An absent revision raises [NoSuchElementException]. */
    fun isPinned(id: VersionId, partition: StorePartition = StorePartition.Objects): Boolean =
        load(id, partition).pinned

    /** Registers an object history head to validate atomically with commit. */
    fun expectObjectHead(expected: VersionId, partition: StorePartition) {
        throw UnsupportedOperationException("Checked revision writes are unavailable in this store")
    }

    /** Finds the highest visible revision in the specified history. */
    fun latestId(objectId: UUID, partition: StorePartition = StorePartition.Objects): VersionId?

    /** Probes an exact revision in this transaction, returning its stored layout and complete argument tree,
     * or null if the revision is absent in [partition]. Backends can read just the header.
     */
    fun probeType(id: VersionId, partition: StorePartition = StorePartition.Objects): StoredType? =
        try { load(id, partition).type } catch (_: NoSuchElementException) { null }

    /** Returns the exact record, or throws [NoSuchElementException] if the ID is absent. */
    fun load(id: VersionId, partition: StorePartition = StorePartition.Objects): StoredObject

    /** Scans [partition] and returns each revision and stored record whose type, ID and payload satisfy [predicate]. */
    fun queryBytes(partition: StorePartition = StorePartition.Objects, predicate: (StoredType, VersionId, ByteArray) -> Boolean): List<Pair<VersionId,StoredObject>>
    /** Scans for the exact layout revision and complete stored type argument tree. */
    fun loadAll(storedType: StoredType, partition: StorePartition = StorePartition.Objects): List<Pair<VersionId, StoredObject>> =
        queryBytes(partition) { type, _, _ -> type == storedType }

    /** Scans all type instantiations of a single layout revision. */
    fun loadAllByLayout(layoutId: VersionId, partition: StorePartition = StorePartition.Objects): List<Pair<VersionId, StoredObject>> =
        queryBytes(partition) { type, _, _ -> type.typeId == layoutId }

    /** Lists revision IDs for the exact layout across all generic instantiations in [partition]. */
    fun revisionIdsByLayout(layoutId: VersionId, partition: StorePartition = StorePartition.Objects): List<VersionId> =
        loadAllByLayout(layoutId, partition).map { it.first }

    /** Persists all pending writes as a single transaction. */
    fun commit()

    /** Discards all pending writes and restores the last committed state. */
    fun rollback()

    /** Releases the root pin, collects unreferenced descendants and returns all physically removed IDs. Published layouts reject explicit deletion and survive collection. */
    fun delete(id: VersionId, partition: StorePartition = StorePartition.Objects): List<VersionId>
}
