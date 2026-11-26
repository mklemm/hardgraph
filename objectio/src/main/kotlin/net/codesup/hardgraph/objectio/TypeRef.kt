/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.store.VersionId

/**
 * Describes a codec argument, including its target, nullability, storage kind, and nested
 * arguments. Parameter targets are bound when the enclosing codec is invoked.
 */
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
