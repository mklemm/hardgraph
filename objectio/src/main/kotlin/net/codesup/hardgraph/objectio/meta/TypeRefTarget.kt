@file:JvmName("TypeRefKt")

package net.codesup.hardgraph.objectio.meta

import java.util.UUID
import net.codesup.hardgraph.objectio.store.VersionId

sealed interface TypeRefTarget {
    data class Layout(val id: VersionId) : TypeRefTarget
    /** Stable identity of the *class* of a hard or soft reference. */
    data class History(val objectId: UUID) : TypeRefTarget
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
