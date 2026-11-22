package net.codesup.hardgraph.objectio.store

import net.codesup.hardgraph.objectio.meta.TypeKind
import java.util.UUID

/**
 * @author Mirko Klemm 2026-11-21
 *
 */
interface ObjectStore {
    fun store(id: UUID, type:StoredType, value: ByteArray)
    fun get(id: UUID): StoredObject
}

data class StoredObject(val type: StoredType, val bytes: ByteArray)

data class StoredType(
    val typeId: UUID,
    val elementType: StoredTypeRef? = null,
    val mapKeyType: StoredTypeRef? = null,
)

data class StoredTypeRef(val typeId: UUID, val isNullable: Boolean, val kind: TypeKind)
