package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.store.ByteStore
import net.codesup.hardgraph.objectio.store.ByteStoreSession
import net.codesup.hardgraph.objectio.store.StoredObject
import net.codesup.hardgraph.objectio.store.StoredType
import java.util.UUID

internal class MemoryStore(
    private val committed: MutableMap<UUID, StoredObject> = mutableMapOf(),
) : ByteStore, ByteStoreSession by MemorySession(committed) {
    override fun session(): ByteStoreSession = MemorySession(committed)

    internal class MemorySession(private val committed: MutableMap<UUID, StoredObject>) : ByteStoreSession {
        private val pending = mutableMapOf<UUID, StoredObject?>()
        val size: Int get() = (committed.keys + pending.keys).count { current(it) != null }

        override fun store(id: UUID, type: StoredType, value: ByteArray) {
            pending[id] = StoredObject(type, value.copyOf())
        }

        override fun load(id: UUID): StoredObject {
            val record = current(id) ?: throw NoSuchElementException("No stored object for ID $id")
            return record.copy(bytes = record.bytes.copyOf())
        }

        override fun delete(id: UUID): ByteArray? {
            val bytes = current(id)?.bytes ?: return null
            pending[id] = null
            return bytes.copyOf()
        }

        override fun commit() {
            for ((id, record) in pending) {
                if (record == null) committed.remove(id) else committed[id] = record
            }
            pending.clear()
        }

        override fun rollback() {
            pending.clear()
        }

        override fun close() = rollback()

        private fun current(id: UUID): StoredObject? =
            if (id in pending) pending[id] else committed[id]
    }
}
