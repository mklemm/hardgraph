package net.codesup.hardgraph.objectio.meta

import java.util.*

/**
 * @author Mirko Klemm 2026-11-20
 *
 */
data class TypeRef<T:Any>(
    val typeId: UUID,
    val isNullable: Boolean,
    val typeKind: TypeKind,
)

enum class TypeKind {
    Primitive,
    ValueType,
    ReferenceType
}
