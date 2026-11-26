/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.store

import net.codesup.hardgraph.objectio.codecs.impl.PrimitiveCodecs
import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.ClassRegistry
import net.codesup.hardgraph.objectio.meta.TypeBound
import net.codesup.hardgraph.objectio.meta.TypeKind
import net.codesup.hardgraph.objectio.meta.TypeRef
import net.codesup.hardgraph.objectio.meta.TypeRefTarget
import net.codesup.hardgraph.objectio.meta.persistent.PayloadEncoding
import net.codesup.hardgraph.objectio.meta.persistent.StoredClassLayout
import net.codesup.hardgraph.objectio.meta.persistent.toTypeRef

/** An unchanged layout may still lead to a dependency that needs publication. */
internal class PendingSchemaChanges(
    private val classRegistry: ClassRegistry,
    private val partition: StorePartition,
) {
    private val visited = mutableSetOf<VersionId>()
    private val pending = mutableMapOf<VersionId, StoredClassLayout>()
    val revisions: Collection<StoredClassLayout> get() = pending.values

    fun collect(layout: ClassLayout<*>) {
        classRegistry.requireWritableLayout(layout.id)
        if (partition != StorePartition.Objects) return
        if (!visited.add(layout.id)) return
        layout.updatedVersion?.let { pending[it.id] = it }
        when (val encoding = layout.payloadEncoding) {
            is PayloadEncoding.Sequence -> collectType(encoding.element.toTypeRef<Any>())
            is PayloadEncoding.MapEntries -> {
                collectType(encoding.key.toTypeRef<Any>())
                collectType(encoding.value.toTypeRef<Any>())
            }
            else -> Unit
        }
        layout.supertypes.forEach(::collectBound)
        layout.typeParameters.forEach { it.upperBounds.forEach(::collectBound) }
        for (property in layout.propertyLayouts) {
            collectType(property.type)
            collectBound(property.declaredType)
        }
        layout.fixedCollectionArguments.forEach(::collectType)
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
    }
}
