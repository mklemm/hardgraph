package net.codesup.hardgraph.objectio.store

import java.util.UUID

interface ByteStore: ByteStoreSession {
    fun session(partition:StorePartition = StorePartition.Objects): ByteStoreSession
}
enum class StorePartition {
    Meta,
    Objects
}

data class StoredType(
    val typeId: UUID,
    val elementType: StoredTypeRef? = null,
    val mapKeyType: StoredTypeRef? = null,
)

