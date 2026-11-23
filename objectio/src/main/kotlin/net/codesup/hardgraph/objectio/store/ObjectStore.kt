package net.codesup.hardgraph.objectio.store

import java.util.UUID

interface ObjectStore: StoreSession {
    fun session(): StoreSession
}

data class StoredType(
    val typeId: UUID,
    val elementType: StoredTypeRef? = null,
    val mapKeyType: StoredTypeRef? = null,
)

