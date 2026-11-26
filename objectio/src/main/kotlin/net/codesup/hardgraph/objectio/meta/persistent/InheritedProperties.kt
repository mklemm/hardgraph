package net.codesup.hardgraph.objectio.meta.persistent

import net.codesup.hardgraph.objectio.codecs.impl.PrimitiveCodecs
import net.codesup.hardgraph.objectio.meta.TypeBound
import net.codesup.hardgraph.objectio.meta.TypeKind
import net.codesup.hardgraph.objectio.meta.TypeRefTarget
import net.codesup.hardgraph.objectio.store.VersionId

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

internal data class InheritedField(val declaringLayout: VersionId, val field: StoredPropertyLayout)

internal fun StoredClassLayoutStructure.inheritedFields(
    descriptor: (VersionId) -> StoredClassLayoutStructure,
): List<InheritedField> {
    if (inheritedPropertyNames.isEmpty()) return emptyList()
    val wanted = inheritedPropertyNames.toMutableSet()
    return buildList {
        for (parent in ancestors(descriptor)) {
            for (field in descriptor(parent.typeId).propertyLayouts) {
                if (wanted.remove(field.name)) add(InheritedField(parent.typeId, field.copy(type = field.type.substitute(parent.arguments))))
            }
            if (wanted.isEmpty()) break
        }
        require(wanted.isEmpty()) { "Missing inherited declarations $wanted for $className" }
    }
}
