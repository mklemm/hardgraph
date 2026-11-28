/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

@file:JvmName("TypeRefKt")

package net.codesup.hardgraph.core.meta

import java.util.UUID
import net.codesup.hardgraph.core.store.VersionId

/**
 * Identifies the target of a type reference: an exact layout, a class history, a parameter slot,
 * or a star projection.
 */
sealed interface TypeRefTarget {
    /**
     * @property id Exact schema revision, or the fixed layout ID of a primitive.
     */
    data class Layout(val id: VersionId) : TypeRefTarget
    /**
     * Stable identity of the *class* of a hard or soft reference.
     *
     * @property objectId History ID of the referenced class layout, shared across its schema revisions.
     */
    data class History(val objectId: UUID) : TypeRefTarget
    /**
     * @property index Zero-based position in the enclosing type's parameter bindings.
     */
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

internal fun TypeRefTarget.forProperty(kind: TypeKind?): TypeRefTarget =
    if (this is TypeRefTarget.Layout && (kind == TypeKind.ReferenceType || kind == TypeKind.SoftReferenceType))
        TypeRefTarget.History(id.objectId)
    else this
