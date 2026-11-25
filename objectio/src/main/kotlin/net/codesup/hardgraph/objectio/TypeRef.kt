package net.codesup.hardgraph.objectio.meta

import java.util.UUID

sealed interface TypeRefTarget {
    data class Layout(val id: UUID) : TypeRefTarget
    data class Parameter(val index: Int) : TypeRefTarget {
        init {
            require(index >= 0) { "Negative type-parameter index: $index" }
        }
    }
    data object Star : TypeRefTarget
}

data class TypeRef<T : Any>(
    val target: TypeRefTarget,
    val isNullable: Boolean,
    val typeKind: TypeKind?,
    val arguments: List<TypeRef<*>> = emptyList(),
) {
    constructor(typeId: UUID, isNullable: Boolean, typeKind: TypeKind, arguments: List<TypeRef<*>> = emptyList()) :
        this(TypeRefTarget.Layout(typeId), isNullable, typeKind, arguments)

    val typeId: UUID
        get() = requireNotNull((target as? TypeRefTarget.Layout)?.id) { "Unbound type reference $target" }
}

enum class TypeKind {
    Primitive,
    ValueType,
    ReferenceType
}
