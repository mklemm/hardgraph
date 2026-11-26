package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.store.VersionId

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
