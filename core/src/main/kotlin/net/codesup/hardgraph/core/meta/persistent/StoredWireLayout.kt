/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.meta.persistent

import net.codesup.hardgraph.core.meta.TypeKind
import net.codesup.hardgraph.core.meta.TypeRefTarget
import net.codesup.hardgraph.core.store.VersionId

/**
 * Physical slots in stream order. Field names and runtime providers belong to the schema revision.
 *
 * @property inlineTypeTag Runtime tag policy contributing to the physical wire format.
 * @property body Physical slots or codec format used for the payload.
 */
data class StoredWireLayout(val inlineTypeTag: InlineTypeTag, val body: WireBody)

private fun StoredTypeRef.wireSlot(wireId: (VersionId) -> VersionId): WireSlot {
    if ((target is TypeRefTarget.Layout || target is TypeRefTarget.History) && (kind == TypeKind.ReferenceType || kind == TypeKind.SoftReferenceType)) {
        return WireSlot(null, isNullable, kind, emptyList())
    }
    val wireTarget = if (target is TypeRefTarget.Layout) TypeRefTarget.Layout(wireId(target.id)) else target
    return WireSlot(wireTarget, isNullable, kind, java.util.List.copyOf(arguments.map { it.wireSlot(wireId) }))
}

internal fun StoredClassLayoutStructure.wireLayout(
    owner: VersionId, descriptor: (VersionId) -> StoredClassLayoutStructure,
    wireId: (VersionId) -> VersionId,
): StoredWireLayout {
    fun slot(ref: StoredTypeRef) = ref.wireSlot(wireId)

    val body = when (val encoding = payloadEncoding) {
        PayloadEncoding.OrderedProperties -> WireBody.Fields(java.util.List.copyOf(
            orderedFields(owner, descriptor).map { slot(it.field.type) }
        ))
        is PayloadEncoding.Content -> WireBody.Content(encoding.root.mapSlots(::slot))
        is PayloadEncoding.EnumByName -> WireBody.EnumByName(encoding.symbols)
        is PayloadEncoding.DescribedCodec -> WireBody.Codec(encoding.format)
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
            if (revision.layout.wireLayout(revision.id, ::descriptor, ::wireId) != history.wireLayout(previous.id)) {
                ids[revision.id] = revision.id
                changed = true
            }
        }
    } while (changed)
    return ids
}
