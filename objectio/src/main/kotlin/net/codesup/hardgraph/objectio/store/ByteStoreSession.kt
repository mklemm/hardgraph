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
    fun store(id: UUID, type:StoredType, value: ByteArray)

    /** Returns the current record, or throws [NoSuchElementException] if the ID is absent. */
    fun load(id: UUID): StoredObject

    /** Persists all pending writes as a single transaction. */
    fun commit()

    /** Discards all pending writes and restores the last committed state. */
    fun rollback()

    fun delete(id: UUID): ByteArray?
}
