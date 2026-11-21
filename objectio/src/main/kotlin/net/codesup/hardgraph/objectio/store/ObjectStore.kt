package net.codesup.hardgraph.objectio.store

import java.util.UUID

/**
 * @author Mirko Klemm 2026-11-21
 *
 */
interface ObjectStore {
    fun store(id: UUID, typeId: UUID, value: ByteArray)
    fun get(id: UUID): StoredObject
}

data class StoredObject(val typeId: UUID, val bytes: ByteArray)
