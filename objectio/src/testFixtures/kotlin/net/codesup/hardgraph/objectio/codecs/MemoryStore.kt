package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.store.ByteStore
import net.codesup.hardgraph.objectio.store.ByteStoreSession
import net.codesup.hardgraph.objectio.store.StoredObject
import net.codesup.hardgraph.objectio.store.StorePartition
import net.codesup.hardgraph.objectio.store.StoredType
import java.util.UUID

internal class MemoryStore(
    private val committed: MutableMap<UUID, StoredObject> = mutableMapOf(),
    private val metadata: MutableMap<UUID, StoredObject> = mutableMapOf(),
) : ByteStore, ByteStoreSession by MemorySession(committed, metadata) {
    override fun session(partition: StorePartition): ByteStoreSession = MemorySession(committed, metadata)

    internal class MemorySession(
        private val objects: MutableMap<UUID, StoredObject>,
        private val metadata: MutableMap<UUID, StoredObject>,
    ) : ByteStoreSession {
        private val pending = mutableMapOf<Pair<StorePartition, UUID>, StoredObject?>()
        val size: Int get() = queryBytes(StorePartition.Objects) { _, _, _ -> true }.size

        private fun committed(partition: StorePartition) =
            if (partition == StorePartition.Meta) metadata else objects

        override fun store(id: UUID, type: StoredType, value: ByteArray, partition: StorePartition) {
            pending[partition to id] = StoredObject(type, value.copyOf())
        }

        override fun load(id: UUID, partition: StorePartition): StoredObject {
            val record = current(id, partition) ?: throw NoSuchElementException("No stored object for ID $id")
            return record.copy(bytes = record.bytes.copyOf())
        }

        override fun delete(id: UUID, partition: StorePartition): ByteArray? {
            val bytes = current(id, partition)?.bytes ?: return null
            pending[partition to id] = null
            return bytes.copyOf()
        }

        override fun commit() {
            for ((key, record) in pending) {
                val (partition, id) = key
                val committed = committed(partition)
                if (record == null) committed.remove(id) else committed[id] = record
            }
            pending.clear()
        }

        override fun rollback() {
            pending.clear()
        }

        override fun close() = rollback()

        override fun queryBytes(
            partition: StorePartition,
            predicate: (StoredType, UUID, ByteArray) -> Boolean,
        ): List<Pair<UUID, StoredObject>> {
            val ids = committed(partition).keys + pending.keys.filter { it.first == partition }.map { it.second }
            return ids.mapNotNull { id ->
                val record = current(id, partition) ?: return@mapNotNull null
                val copy = record.copy(bytes = record.bytes.copyOf())
                if (predicate(copy.type, id, copy.bytes)) id to copy else null
            }
        }

        override fun loadAll(storedType: StoredType, partition: StorePartition): List<Pair<UUID, StoredObject>> =
            queryBytes(partition) { type, _, _ -> type.typeId == storedType.typeId }

        private fun current(id: UUID, partition: StorePartition): StoredObject? {
            val key = partition to id
            return if (key in pending) pending[key] else committed(partition)[id]
        }
    }
}
