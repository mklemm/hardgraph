package net.codesup.hardgraph.objectio.store

import java.util.UUID

interface ByteStore: ByteStoreSession {
    fun session(): ByteStoreSession
}

data class StoredType(
    val typeId: UUID,
    val elementType: StoredTypeRef? = null,
    val mapKeyType: StoredTypeRef? = null,
)

