/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.meta.persistent

import net.codesup.hardgraph.core.DataSink
import net.codesup.hardgraph.core.InvalidRecordLengthException
import net.codesup.hardgraph.core.DataSource
import net.codesup.hardgraph.core.meta.TypeKind
import net.codesup.hardgraph.core.meta.TypeRef
import net.codesup.hardgraph.core.meta.TypeRefTarget
import net.codesup.hardgraph.core.store.VersionId
import net.codesup.hardgraph.core.store.getVersionId
import net.codesup.hardgraph.core.store.putVersionId

/**
 * Persists the type information needed to bind a codec slot, including nullable values,
 * reference kinds, and nested argument slots.
 *
 * @property target Exact layout, class history, enclosing parameter or star referenced by this slot.
 * @property isNullable Whether the wire slot permits null.
 * @property kind Storage rule for the slot, or null when the binding supplies it.
 * @property arguments Recursively stored generic slots, in positional order.
 */
data class StoredTypeRef(
    val target: TypeRefTarget,
    val isNullable: Boolean,
    val kind: TypeKind?,
    val arguments: List<StoredTypeRef> = emptyList(),
) {
    init {
        when (target) {
            is TypeRefTarget.Layout -> require(kind != null) { "A stored layout requires a type kind" }
            is TypeRefTarget.History -> require(kind == TypeKind.ReferenceType || kind == TypeKind.SoftReferenceType)
            is TypeRefTarget.Parameter -> require(arguments.isEmpty()) { "A stored type parameter cannot have arguments" }
            TypeRefTarget.Star -> require(isNullable && kind == null && arguments.isEmpty()) {
                "Invalid stored star projection"
            }
        }
    }

    /**
     * Describes a stored slot targeting an exact layout revision with the given wire kind and arguments.
     *
     * @param typeId ID of the exact target layout revision.
     * @param isNullable Whether the wire slot permits null.
     * @param kind Storage rule for the slot, or null when the binding supplies it.
     * @param arguments Recursively stored generic slots, in positional order.
     */
    constructor(typeId: VersionId, isNullable: Boolean, kind: TypeKind, arguments: List<StoredTypeRef> = emptyList()) :
        this(TypeRefTarget.Layout(typeId), isNullable, kind, arguments)

    /** Exact layout revision. Access requires a layout target. */
    val typeId: VersionId
        get() = requireNotNull((target as? TypeRefTarget.Layout)?.id) { "Unbound stored type reference $target" }
}

/** Copies a bound or declared reference into its persistent metadata representation. */
fun TypeRef<*>.toStoredTypeRef(): StoredTypeRef =
    StoredTypeRef(target, isNullable, typeKind, arguments.map { it.toStoredTypeRef() })

/** Converts the persisted slot to its runtime type reference without resolving the target. */
fun <T : Any> StoredTypeRef.toTypeRef(): TypeRef<T> =
    TypeRef(target, isNullable, kind, arguments.map { it.toTypeRef<Any>() })

/** Writes the argument count followed by each recursive type reference in declaration order. */
fun DataSink.putStoredTypeRefs(refs: List<StoredTypeRef>) {
    putInt(refs.size)
    for (ref in refs) putStoredTypeRef(ref)
}

/** Reads a counted list of type references, rejecting a negative argument count. */
fun DataSource.getStoredTypeRefs(): List<StoredTypeRef> {
    val count = getInt()
    if (count < 0) throw InvalidRecordLengthException("Negative type argument count: $count")
    return buildList { repeat(count) { add(getStoredTypeRef()) } }
}

/** Writes the target tag and identity, nullability, storage kind and nested arguments of [ref]. */
fun DataSink.putStoredTypeRef(ref: StoredTypeRef) {
    when (val target = ref.target) {
        is TypeRefTarget.Layout -> putByte(0).putVersionId(target.id)
        is TypeRefTarget.History -> putByte(3).putUuid(target.objectId)
        is TypeRefTarget.Parameter -> putByte(1).putInt(target.index)
        TypeRefTarget.Star -> putByte(2)
    }
    putBoolean(ref.isNullable)
    putNullableString(ref.kind?.name)
    putStoredTypeRefs(ref.arguments)
}

/** Reads one recursive type reference in the format written by [putStoredTypeRef]. */
fun DataSource.getStoredTypeRef(): StoredTypeRef {
    val target = when (val tag = getByte().toInt()) {
        0 -> TypeRefTarget.Layout(getVersionId())
        1 -> TypeRefTarget.Parameter(getInt())
        2 -> TypeRefTarget.Star
        3 -> TypeRefTarget.History(getUuid())
        else -> throw IllegalArgumentException("Unknown stored type reference tag $tag")
    }
    return StoredTypeRef(target, getBoolean(), getNullableString()?.let(TypeKind::valueOf), getStoredTypeRefs())
}
