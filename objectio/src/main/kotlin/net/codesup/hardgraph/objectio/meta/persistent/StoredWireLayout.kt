package net.codesup.hardgraph.objectio.meta.persistent

import net.codesup.hardgraph.objectio.meta.TypeKind
import net.codesup.hardgraph.objectio.meta.TypeRefTarget
import net.codesup.hardgraph.objectio.store.VersionId

/** Physical slots in stream order. Field names and runtime providers belong to the schema revision. */
data class StoredWireLayout(val inlineTypeTag: InlineTypeTag, val body: WireBody)

sealed interface WireBody {
    data class Fields(val slots: List<WireSlot>) : WireBody
    data class Sequence(val element: WireSlot) : WireBody
    data class MapEntries(val key: WireSlot, val value: WireSlot) : WireBody
    data class EnumByName(val symbols: List<String>) : WireBody
    data class Codec(val format: PayloadEncoding.Codec) : WireBody
}

/** Concrete inline targets identify wire layouts. A concrete object reference carries only an ID. */
data class WireSlot(val target: TypeRefTarget?, val nullable: Boolean, val kind: TypeKind?, val arguments: List<WireSlot>)

private fun StoredTypeRef.wireSlot(wireId: (VersionId) -> VersionId): WireSlot {
    if ((target is TypeRefTarget.Layout || target is TypeRefTarget.History) && (kind == TypeKind.ReferenceType || kind == TypeKind.SoftReferenceType)) {
        return WireSlot(null, isNullable, kind, emptyList())
    }
    val wireTarget = if (target is TypeRefTarget.Layout) TypeRefTarget.Layout(wireId(target.id)) else target
    return WireSlot(wireTarget, isNullable, kind, java.util.List.copyOf(arguments.map { it.wireSlot(wireId) }))
}

internal fun StoredClassLayoutStructure.wireLayout(
    descriptor: (VersionId) -> StoredClassLayoutStructure,
    wireId: (VersionId) -> VersionId,
): StoredWireLayout {
    fun slot(ref: StoredTypeRef) = ref.wireSlot(wireId)

    val body = when (val encoding = payloadEncoding) {
        PayloadEncoding.OrderedProperties -> WireBody.Fields(java.util.List.copyOf(
            propertyLayouts.map { slot(it.type) } + inheritedFields(descriptor).map { slot(it.field.type) }
        ))
        is PayloadEncoding.Sequence -> WireBody.Sequence(slot(encoding.element))
        is PayloadEncoding.MapEntries -> WireBody.MapEntries(slot(encoding.key), slot(encoding.value))
        is PayloadEncoding.EnumByName -> WireBody.EnumByName(encoding.symbols)
        is PayloadEncoding.Codec -> WireBody.Codec(encoding)
    }
    return StoredWireLayout(inlineTypeTag, body)
}

/** Start by sharing each predecessor's wire layout. Propagate actual inline-format changes to a fixed point. */
internal fun assignWireLayouts(revisions: List<StoredClassLayout>, history: StoredClassRegistry): Map<VersionId, VersionId> {
    val pending = revisions.associateBy { it.id }
    val ids = revisions.associate { it.id to (it.previousVersion?.wireLayoutId ?: it.id) }.toMutableMap()
    fun descriptor(id: VersionId) = (pending[id] ?: requireNotNull(history.layout(id)) { "Missing layout $id" }).layout
    fun wireId(id: VersionId) = ids[id] ?: history.layout(id)?.wireLayoutId ?: id // Primitives have fixed IDs.
    do {
        var changed = false
        for (revision in revisions) {
            val previous = revision.previousVersion ?: continue
            if (ids[revision.id] == revision.id) continue
            if (revision.layout.wireLayout(::descriptor, ::wireId) != history.wireLayout(previous.id)) {
                ids[revision.id] = revision.id
                changed = true
            }
        }
    } while (changed)
    return ids
}
