/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.store

import java.util.UUID

/**
 * An object store with one pending transaction per instance. Writes are visible to reads
 * on the same instance and remain pending until [commit] or [rollback].
 *
 * @author Mirko Klemm 2026-11-21
 *
 */
interface ByteStoreSession: AutoCloseable {
    fun store(id: VersionId, type:StoredType, value: ByteArray, partition: StorePartition = StorePartition.Objects)

    /** Inserts an immutable revision and returns false if the key already exists. */
    fun insert(id: VersionId, type: StoredType, value: ByteArray, partition: StorePartition = StorePartition.Objects): Boolean

    /** Sets root status on an existing revision and returns whether it changed. */
    fun setPinned(id: VersionId, pinned: Boolean, partition: StorePartition = StorePartition.Objects): Boolean

    fun isPinned(id: VersionId, partition: StorePartition = StorePartition.Objects): Boolean =
        load(id, partition).pinned

    /** Finds the highest visible revision in the specified history. */
    fun latestId(objectId: UUID, partition: StorePartition = StorePartition.Objects): VersionId?

    /** Returns the exact record, or throws [NoSuchElementException] if the ID is absent. */
    fun load(id: VersionId, partition: StorePartition = StorePartition.Objects): StoredObject

    fun queryBytes(partition: StorePartition = StorePartition.Objects, predicate: (StoredType, VersionId, ByteArray) -> Boolean): List<Pair<VersionId,StoredObject>>
    fun loadAll(storedType: StoredType, partition: StorePartition = StorePartition.Objects): List<Pair<VersionId,StoredObject>>

    /** Persists all pending writes as a single transaction. */
    fun commit()

    /** Discards all pending writes and restores the last committed state. */
    fun rollback()

    fun delete(id: VersionId, partition: StorePartition = StorePartition.Objects): ByteArray?
}
