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
    val arguments: List<StoredTypeRef> = emptyList(),
) {
    constructor(typeId: UUID, elementType: StoredTypeRef?, mapKeyType: StoredTypeRef? = null) :
        this(typeId, listOfNotNull(mapKeyType, elementType)) {
        require(mapKeyType == null || elementType != null) { "A stored map requires a value type" }
    }

    val elementType: StoredTypeRef? get() = arguments.lastOrNull()
    val mapKeyType: StoredTypeRef? get() = arguments.firstOrNull().takeIf { arguments.size == 2 }
}

