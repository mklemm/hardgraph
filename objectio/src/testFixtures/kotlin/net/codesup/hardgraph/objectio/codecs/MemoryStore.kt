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
import net.codesup.hardgraph.objectio.store.isPublishedLayout
import net.codesup.hardgraph.objectio.store.ReferenceGraph
import java.util.UUID

internal class MemoryStore(
    private val committed: MutableMap<VersionId, StoredObject> = mutableMapOf(),
    private val metadata: MutableMap<VersionId, StoredObject> = mutableMapOf(),
    private val heads: MutableMap<String, VersionId> = mutableMapOf(),
) : ByteStore {

    override fun close() = Unit

    override fun session(): ByteStoreSession = MemorySession(committed, metadata, heads)

    internal class MemorySession(
        private val objects: MutableMap<VersionId, StoredObject>,
        private val metadata: MutableMap<VersionId, StoredObject>,
        private val heads: MutableMap<String, VersionId>,
    ) : ByteStoreSession {
        private val pending = mutableMapOf<Pair<StorePartition, VersionId>, StoredObject?>()
        val size: Int get() = queryBytes(StorePartition.Objects) { _, _, _ -> true }.size

        private fun committed(partition: StorePartition) =
            if (partition == StorePartition.Meta) metadata else objects

        private val originalHeads = mutableMapOf<String, VersionId?>()
        private val pendingHeads = mutableMapOf<String, VersionId?>()

        override fun schemaHead(className: String): VersionId? = synchronized(heads) {
            if (className in pendingHeads) pendingHeads[className] else heads[className]
        }

        private fun nameFor(history: UUID): String? =
            (heads.keys + pendingHeads.keys).firstOrNull { schemaHead(it)?.objectId == history }

        override fun schemaHead(history: UUID): VersionId? = synchronized(heads) {
            nameFor(history)?.let(::schemaHead)
        }

        private fun setHead(name: String, revision: VersionId?) {
            if (name !in originalHeads) originalHeads[name] = heads[name]
            pendingHeads[name] = revision
        }

        override fun advanceSchemaHead(className: String, expected: VersionId?, revision: VersionId) = synchronized(heads) {
            require(expected == null || expected.objectId == revision.objectId && expected < revision)
            val owner = nameFor(revision.objectId)
            check(owner == null || owner == className) { "Layout history ${revision.objectId} already belongs to $owner" }
            val current = schemaHead(className)
            check(current == expected || current == revision) { "Layout ID for $className changed since the registry was opened" }
            setHead(className, revision)
        }

        override fun store(id: VersionId, type: StoredType, value: ByteArray, partition: StorePartition) {
            val old = current(id, partition)
            if (old != null && old.type.isPublishedLayout(partition)) {
                old.requireSameRevision(id, StoredObject(type, value))
                return
            }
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

        override fun delete(id: VersionId, partition: StorePartition): List<VersionId> = synchronized(heads) {
            graph(partition).delete(id, partition)
        }

        override var rollbackOnly = RollbackOnly()
            private set

        override fun commit() = synchronized(heads) {
            rollbackOnly.checkCommit(::rollback)
            try {
                for ((key, replacement) in pending) {
                    val (partition, id) = key
                    val existing = committed(partition)[id] ?: continue
                    if (existing.type.isPublishedLayout(partition)) {
                        checkNotNull(replacement) { "Cannot delete published layout $id" }
                        existing.requireSameRevision(id, replacement)
                    }
                }
                for ((name, expected) in originalHeads) {
                    check(heads[name] == expected) { "Layout ID for $name changed since the registry was opened" }
                }
                for ((name, revision) in pendingHeads) {
                    check(revision == null || (heads.keys + pendingHeads.keys).none {
                        it != name && schemaHead(it)?.objectId == revision.objectId
                    }) { "Conflicting history for $name" }
                }
            } catch (failure: Throwable) {
                rollback()
                throw failure
            }
            for ((name, head) in pendingHeads) if (head == null) heads.remove(name) else heads[name] = head
            pendingHeads.clear()
            originalHeads.clear()
            for ((key, record) in pending) {
                val (partition, id) = key
                val committed = committed(partition)
                if (record == null) committed.remove(id) else committed[id] = record
            }
            pending.clear()
        }

        override fun rollback() {
            pendingHeads.clear()
            originalHeads.clear()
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
