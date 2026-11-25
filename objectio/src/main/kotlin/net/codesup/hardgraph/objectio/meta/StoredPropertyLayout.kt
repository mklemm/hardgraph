package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.store.StoredTypeRef
import kotlin.reflect.KVisibility

data class StoredPropertyLayout(
    val name: String,
    val type: StoredTypeRef,
    val declaredType: TypeBound = type.asInvariantDeclaration(),
    val visibility: KVisibility? = null,
    val isVar: Boolean = false,
)

// For programmatically constructed fields whose codec type is also their declared type.
internal fun StoredTypeRef.asInvariantDeclaration(): TypeBound = TypeBound(
    target, isNullable, if (target == TypeRefTarget.Star) null else kotlin.reflect.KVariance.INVARIANT,
    arguments.map { it.asInvariantDeclaration() },
)
