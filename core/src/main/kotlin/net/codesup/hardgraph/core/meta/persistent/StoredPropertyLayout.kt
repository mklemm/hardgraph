/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.meta.persistent

import net.codesup.hardgraph.core.meta.ProviderId
import java.util.UUID
import kotlin.reflect.KVisibility
import net.codesup.hardgraph.core.meta.TypeBound
import net.codesup.hardgraph.core.meta.TypeRefTarget

/**
 * Describes a persisted field by name, codec type, declared Kotlin type, visibility, and
 * mutability.
 *
 * @property name Property name in this revision of its declaring class.
 * @property type Wire slot type used by the codec for this field.
 * @property declaredType Kotlin declaration tree, preserving nested projections independently of the wire type.
 * @property visibility Recorded Kotlin visibility, or null when unavailable.
 * @property isVar True for a declared `var`, false for a `val`.
 */
data class StoredPropertyLayout(
    val name: String,
    val type: StoredTypeRef,
    val declaredType: TypeBound = type.asInvariantDeclaration(),
    val visibility: KVisibility? = null,
    val isVar: Boolean = false,
    /** Stable within the declaring class history, including after a rename. */
    val localId: UUID = UUID.randomUUID(),
    /** Last explicit rename, including a hint installed on a newly created store. */
    val previousName: String? = null,
    /** True if the Kotlin constructor or instance initializer provides a value. */
    val hasDeclaredDefault: Boolean = false,
    /** Reconstruction policy, or null for a field with a payload slot. */
    val transientDefault: TransientDefault? = null,
    /** Exact supplier contract to resolve on reopen for a supplied transient default. */
    val defaultSupplierId: ProviderId? = null,
) {
    init {
        require((transientDefault == TransientDefault.Supplied) == (defaultSupplierId != null)) {
            "A supplied transient default requires a provider ID on $name"
        }
    }
}

// For programmatically constructed fields whose codec type is also their declared type.
internal fun StoredTypeRef.asInvariantDeclaration(): TypeBound = TypeBound(
    target, isNullable, if (target == TypeRefTarget.Star) null else kotlin.reflect.KVariance.INVARIANT,
    arguments.map { it.asInvariantDeclaration() },
)
