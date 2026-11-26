/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.store.VersionId
import net.codesup.hardgraph.objectio.store.ByteStore
import net.codesup.hardgraph.objectio.store.ByteStoreSession
import net.codesup.hardgraph.objectio.store.StoredObject
import net.codesup.hardgraph.objectio.store.StorePartition
import net.codesup.hardgraph.objectio.store.StoredType
import net.codesup.hardgraph.objectio.store.RollbackOnly
import net.codesup.hardgraph.objectio.store.requireSameRevision
import net.codesup.hardgraph.objectio.store.ReferenceGraph
import java.util.UUID

internal class MemoryStore(
    private val committed: MutableMap<VersionId, StoredObject> = mutableMapOf(),
    private val metadata: MutableMap<VersionId, StoredObject> = mutableMapOf(),
) : ByteStore {
    override fun close() = Unit

    override fun session(): ByteStoreSession = MemorySession(committed, metadata)

    internal class MemorySession(
        private val objects: MutableMap<VersionId, StoredObject>,
        private val metadata: MutableMap<VersionId, StoredObject>,
    ) : ByteStoreSession {
        private val pending = mutableMapOf<Pair<StorePartition, VersionId>, StoredObject?>()
        val size: Int get() = queryBytes(StorePartition.Objects) { _, _, _ -> true }.size

        private fun committed(partition: StorePartition) =
            if (partition == StorePartition.Meta) metadata else objects

        override fun store(id: VersionId, type: StoredType, value: ByteArray, partition: StorePartition) {
            val old = current(id, partition)
            require(old == null || old.hardReferences.isEmpty()) { "Cannot overwrite a source of hard references: $id" }
            pending[partition to id] = StoredObject(type, value.copyOf(), old?.pinned ?: false, old?.incomingReferences ?: 0)
        }

        override fun insert(id: VersionId, type: StoredType, value: ByteArray, partition: StorePartition, hardReferences: List<VersionId>): Boolean {
            if (current(id, partition) != null) return false
            check(hardReferences.all { it == id || current(it, partition) != null }) { "Missing hard-reference target" }
            pending[partition to id] = StoredObject(type, value.copyOf(), hardReferences = hardReferences.toList())
            graph(partition).retain(hardReferences)
            return true
        }

        override fun insertGraph(records: Map<VersionId, StoredObject>, partition: StorePartition) {
            val before = pending.toMap()
            try {
                val retain = mutableListOf<VersionId>()
                for ((id, record) in records) {
                    require(!record.pinned && record.incomingReferences == 0L)
                    val previous = current(id, partition)
                    if (previous != null) previous.requireSameRevision(id, record)
                    else {
                        pending[partition to id] = record.copy(bytes = record.bytes.copyOf(), hardReferences = record.hardReferences.toList())
                        retain.addAll(record.hardReferences)
                    }
                }
                graph(partition).retain(retain)
            } catch (failure: Throwable) {
                pending.clear()
                pending.putAll(before)
                throw failure
            }
        }

        override fun setPinned(id: VersionId, pinned: Boolean, partition: StorePartition): Boolean {
            val record = current(id, partition) ?: throw NoSuchElementException("No stored object for ID $id")
            if (record.pinned == pinned) return false
            pending[partition to id] = record.copy(pinned = pinned)
            return true
        }

        override fun latestId(objectId: UUID, partition: StorePartition): VersionId? =
            queryBytes(partition) { _, id, _ -> id.objectId == objectId }
                .maxByOrNull { it.first }?.first

        override fun load(id: VersionId, partition: StorePartition): StoredObject {
            val record = current(id, partition) ?: throw NoSuchElementException("No stored object for ID $id")
            return record.copy(bytes = record.bytes.copyOf())
        }

        private fun graph(partition: StorePartition) = ReferenceGraph(
            lock = { current(it, partition) },
            update = { id, record -> pending[partition to id] = record },
            remove = { pending[partition to it] = null },
        )

        override fun delete(id: VersionId, partition: StorePartition): List<VersionId> = graph(partition).delete(id)

        override var rollbackOnly = RollbackOnly()
            private set

        override fun commit() {
            rollbackOnly.checkCommit(::rollback)
            for ((key, record) in pending) {
                val (partition, id) = key
                val committed = committed(partition)
                if (record == null) committed.remove(id) else committed[id] = record
            }
            pending.clear()
        }

        override fun rollback() {
            rollbackOnly = RollbackOnly()
            pending.clear()
        }

        override fun close() = rollback()

        override fun queryBytes(
            partition: StorePartition,
            predicate: (StoredType, VersionId, ByteArray) -> Boolean,
        ): List<Pair<VersionId, StoredObject>> {
            val ids = committed(partition).keys + pending.keys.filter { it.first == partition }.map { it.second }
            return ids.mapNotNull { id ->
                val record = current(id, partition) ?: return@mapNotNull null
                val copy = record.copy(bytes = record.bytes.copyOf())
                if (predicate(copy.type, id, copy.bytes)) id to copy else null
            }
        }

        private fun current(id: VersionId, partition: StorePartition): StoredObject? {
            val key = partition to id
            return if (key in pending) pending[key] else committed(partition)[id]
        }
    }
}
