/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.meta.persistent

import java.util.UUID
import net.codesup.hardgraph.core.codecs.impl.PrimitiveCodecs
import net.codesup.hardgraph.core.meta.PropertyId
import net.codesup.hardgraph.core.meta.TypeBound
import net.codesup.hardgraph.core.meta.TypeKind
import net.codesup.hardgraph.core.meta.TypeRefTarget
import net.codesup.hardgraph.core.store.VersionId

internal fun StoredTypeRef.substitute(parameters: List<StoredTypeRef>): StoredTypeRef = when (val slot = target) {
    is TypeRefTarget.Parameter -> {
        val bound = requireNotNull(parameters.getOrNull(slot.index)) { "Unbound type parameter ${slot.index}" }
        bound.copy(isNullable = isNullable || bound.isNullable, kind = kind ?: bound.kind)
    }
    is TypeRefTarget.History, is TypeRefTarget.Layout -> copy(arguments = arguments.map { it.substitute(parameters) })
    TypeRefTarget.Star -> this
}

private fun TypeBound.asTypeRef(descriptor: (VersionId) -> StoredClassLayoutStructure): StoredTypeRef {
    val kind = (target as? TypeRefTarget.Layout)?.let {
        if (PrimitiveCodecs.classFor(it.id) != null) TypeKind.Primitive else descriptor(it.id).kind
    }
    return StoredTypeRef(target, isNullable, kind, arguments.map { it.asTypeRef(descriptor) })
}

/** Direct parents precede more distant ancestors. Each instantiation is expressed in the child's slots. */
internal fun StoredClassLayoutStructure.ancestors(
    descriptor: (VersionId) -> StoredClassLayoutStructure,
): Sequence<StoredTypeRef> = sequence {
    val queue = ArrayDeque(supertypes.map { it.asTypeRef(descriptor) })
    val seen = mutableSetOf<VersionId>()
    while (queue.isNotEmpty()) {
        val parent = queue.removeFirst()
        if (!seen.add(parent.typeId)) continue
        yield(parent)
        descriptor(parent.typeId).supertypes.mapTo(queue) { it.asTypeRef(descriptor).substitute(parent.arguments) }
    }
}

/** Resolves the stored slot sequence against the exact supertype revisions, substituting their arguments. */
internal fun StoredClassLayoutStructure.orderedFields(
    id: VersionId, descriptor: (VersionId) -> StoredClassLayoutStructure,
): List<ResolvedProperty> {
    val local = propertyLayouts.map { ResolvedProperty(id, it) }
    if (propertyOrder.isEmpty()) return local
    val fields = local.associateByTo(mutableMapOf()) { PropertyId(id.objectId, it.field.localId) }
    val missing = propertyOrder.toMutableSet()
    require(missing.containsAll(fields.keys)) { "Missing declared slot on $className" }
    missing.removeAll(fields.keys)
    for (parent in ancestors(descriptor)) {
        for (field in descriptor(parent.typeId).propertyLayouts) {
            val key = PropertyId(parent.typeId.objectId, field.localId)
            if (missing.remove(key)) {
                fields[key] = ResolvedProperty(parent.typeId, field.copy(type = field.type.substitute(parent.arguments)))
            }
        }
        if (missing.isEmpty()) break
    }
    require(missing.isEmpty()) { "Missing inherited declarations $missing for $className" }
    return propertyOrder.map(fields::getValue)
}

/** Physical fields only. The unfiltered declaration sequence retains transient positions. */
internal fun StoredClassLayoutStructure.wireFields(
    id: VersionId, descriptor: (VersionId) -> StoredClassLayoutStructure,
) = orderedFields(id, descriptor).filter { it.field.transientDefault == null }

/** Select inherited declarations once at publication; subsequent reads use only qualified IDs. */
internal fun StoredClassLayoutStructure.orderProperties(
    owner: VersionId, inheritedNames: Set<Pair<UUID, String>>, previous: StoredClassLayoutStructure?,
    descriptor: (VersionId) -> StoredClassLayoutStructure,
): List<PropertyId> {
    if (inheritedNames.isEmpty()) return emptyList()
    val selected = propertyLayouts.mapTo(linkedSetOf()) { PropertyId(owner.objectId, it.localId) }
    val wanted = inheritedNames.toMutableSet()
    for (parent in ancestors(descriptor)) {
        for (field in descriptor(parent.typeId).propertyLayouts) {
            if (wanted.remove(parent.typeId.objectId to field.name)) selected.add(PropertyId(parent.typeId.objectId, field.localId))
        }
        if (wanted.isEmpty()) break
    }
    require(wanted.isEmpty()) { "Missing inherited declarations $wanted for $className" }
    val oldOrder = previous?.propertyOrder.orEmpty().ifEmpty {
        previous?.propertyLayouts.orEmpty().map { PropertyId(owner.objectId, it.localId) }
    }
    return oldOrder.filter { selected.remove(it) } + selected
}
