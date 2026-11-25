package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.store.VersionId

sealed interface TypeRefTarget {
    data class Layout(val id: VersionId) : TypeRefTarget
    data class Parameter(val index: Int) : TypeRefTarget {
        init {
            require(index >= 0) { "Negative type-parameter index: $index" }
        }
        /** Resolve this reference within its declaring layout. Synthetic collection slots may have no declaration. */
        fun resolve(parameters: List<TypeParameter>): TypeParameter? =
            parameters.getOrNull(index)?.takeIf { it.target == this }
    }
    data object Star : TypeRefTarget
}

data class TypeRef<T : Any>(
    val target: TypeRefTarget,
    val isNullable: Boolean,
    val typeKind: TypeKind?,
    val arguments: List<TypeRef<*>> = emptyList(),
) {
    constructor(typeId: VersionId, isNullable: Boolean, typeKind: TypeKind, arguments: List<TypeRef<*>> = emptyList()) :
        this(TypeRefTarget.Layout(typeId), isNullable, typeKind, arguments)

    val typeId: VersionId
        get() = requireNotNull((target as? TypeRefTarget.Layout)?.id) { "Unbound type reference $target" }
}

enum class TypeKind {
    Primitive,
    ValueType,
    /** Hard reference to an exact object version. */
    ReferenceType,
    /** Reference to the latest visible version of an object history. */
    SoftReferenceType
}
