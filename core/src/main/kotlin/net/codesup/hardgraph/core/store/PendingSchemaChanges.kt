/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.store

import net.codesup.hardgraph.core.meta.persistent.slots
import net.codesup.hardgraph.core.codecs.impl.PrimitiveCodecs
import net.codesup.hardgraph.core.meta.ClassModality
import net.codesup.hardgraph.core.meta.directSealedSubtypes
import net.codesup.hardgraph.core.meta.ClassLayout
import net.codesup.hardgraph.core.meta.ClassRegistry
import net.codesup.hardgraph.core.meta.TypeBound
import net.codesup.hardgraph.core.meta.TypeKind
import net.codesup.hardgraph.core.meta.TypeRef
import net.codesup.hardgraph.core.meta.TypeRefTarget
import net.codesup.hardgraph.core.meta.persistent.contentRoot
import net.codesup.hardgraph.core.meta.persistent.StoredClassLayout
import net.codesup.hardgraph.core.meta.persistent.toTypeRef

/** An unchanged layout may still lead to a dependency that needs publication. */
internal class PendingSchemaChanges(
    private val classRegistry: ClassRegistry,
    private val partition: StorePartition,
    private val published: PublishedSchema? = null,
    private val includeSealedSubtypes: Boolean = false,
) {
    private val visited = mutableSetOf<VersionId>()
    val layoutIds: Set<VersionId> get() = visited
    val requiredHeads = mutableSetOf<VersionId>()
    val explicit get() = published != null
    private val pending = mutableMapOf<VersionId, StoredClassLayout>()
    val revisions: Collection<StoredClassLayout> get() = pending.values

    fun collect(layout: ClassLayout<*>) {
        classRegistry.requireWritableLayout(layout.id)
        if (partition != StorePartition.Objects) return
        if (published != null) {
            if (layout.id in visited) return
            requiredHeads.addAll(published.requiredHeads(layout))
            visited.add(layout.id)
            return
        }
        if (!visited.add(layout.id)) return
        layout.updatedVersion?.let { pending[it.id] = it }
        layout.payloadEncoding.contentRoot?.slots()?.forEach { collectType(it.toTypeRef<Any>()) }
        layout.supertypes.forEach(::collectBound)
        layout.typeParameters.forEach { it.upperBounds.forEach(::collectBound) }
        for (property in layout.propertyLayouts) {
            collectType(property.type)
            collectBound(property.declaredType)
        }
        layout.fixedCollectionArguments.forEach(::collectType)
        if (includeSealedSubtypes && layout.modality == ClassModality.Sealed) {
            layout.kClass.directSealedSubtypes().filter(classRegistry::hasLayoutFor).forEach {
                collect(classRegistry.layoutFor(it))
            }
        }
    }

    private fun collectBound(bound: TypeBound) {
        val id = when (val target = bound.target) {
            is TypeRefTarget.History -> classRegistry.historyHead(target)
            is TypeRefTarget.Layout -> target.id.takeUnless { PrimitiveCodecs.classFor(it) != null }
            else -> null
        }
        if (id != null) collect(requireNotNull(classRegistry.layoutById(id)))
        bound.arguments.forEach(::collectBound)
    }

    fun collectType(argument: TypeRef<*>) {
        if (argument.target !is TypeRefTarget.Layout && argument.target !is TypeRefTarget.History) return
        if (argument.typeKind != TypeKind.Primitive) {
            collect(classRegistry.layoutFor(argument))
        }
        argument.arguments.forEach(::collectType)
    }

    fun clear() {
        visited.clear()
        pending.clear()
        requiredHeads.clear()
    }
}
