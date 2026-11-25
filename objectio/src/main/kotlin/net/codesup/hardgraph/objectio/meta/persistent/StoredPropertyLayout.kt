package net.codesup.hardgraph.objectio.meta.persistent

import kotlin.reflect.KVisibility
import net.codesup.hardgraph.objectio.meta.TypeBound
import net.codesup.hardgraph.objectio.meta.TypeRefTarget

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
