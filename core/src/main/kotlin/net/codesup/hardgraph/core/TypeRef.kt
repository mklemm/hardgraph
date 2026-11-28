/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.meta

import net.codesup.hardgraph.core.store.VersionId

/**
 * Describes a codec argument, including its target, nullability, storage kind, and nested
 * arguments. Parameter targets are bound when the enclosing codec is invoked.
 *
 * @property target Layout revision, class history, parameter or star to resolve at this position.
 * @property isNullable Whether this slot permits a null value.
 * @property typeKind Storage rule for the slot, or null when the binding supplies it.
 * @property arguments Nested wire type arguments in positional order.
 */
data class TypeRef<T : Any>(
    val target: TypeRefTarget,
    val isNullable: Boolean,
    val typeKind: TypeKind?,
    val arguments: List<TypeRef<*>> = emptyList(),
) {
    /**
     * Refers to one exact layout revision with the supplied storage kind, nullability and type arguments.
     *
     * @param typeId ID of the exact target layout revision.
     * @param isNullable Whether this slot permits a null value.
     * @param typeKind Storage rule for the slot, or null when the binding supplies it.
     * @param arguments Nested wire type arguments in positional order.
     */
    constructor(typeId: VersionId, isNullable: Boolean, typeKind: TypeKind, arguments: List<TypeRef<*>> = emptyList()) :
        this(TypeRefTarget.Layout(typeId), isNullable, typeKind, arguments)

    /** Exact layout revision. Access requires a layout target. */
    val typeId: VersionId
        get() = requireNotNull((target as? TypeRefTarget.Layout)?.id) { "Unbound type reference $target" }
}
