/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs

import net.codesup.hardgraph.core.meta.forProperty
import net.codesup.hardgraph.core.meta.persistent.StoredTypeRef
import net.codesup.hardgraph.core.meta.persistent.toStoredTypeRef
import net.codesup.hardgraph.core.store.StoredType
import net.codesup.hardgraph.core.meta.TypeRef
import net.codesup.hardgraph.core.meta.ClassLayout

/**
 * A value delegate and its type information for one codec call.
 *
 * @property type Wire type of this slot, including its storage rule and nullability.
 * @property codec Delegate that reads and writes values of the bound type.
 * @property arguments Bound delegates for the type's own generic arguments, in positional order.
 */
data class CodecArgument<T : Any>(
    val type: TypeRef<T>,
    val codec: ValueCodec<T>,
    val arguments: List<CodecArgument<*>> = emptyList(),
)


internal fun <T : Any> CodecArgument<T>.classLayout(): ClassLayout<T> {
    val classCodec = checkNotNull(codec as? ClassValueCodec<T>) {
        "No class layout for ${codec.valueClass.qualifiedName}"
    }
    return classCodec.supportedClassLayout
}

internal fun CodecArgument<*>.storedType(): StoredType =
    StoredType(type.typeId, type.arguments.map { it.toStoredTypeRef() })

// A generic record keeps the exact arguments used by its writer. A referring declaration may
// have been bound against a newer revision of the same referenced argument class.
internal fun StoredType.matchesReference(expected: StoredType): Boolean {
    fun matches(actual: StoredTypeRef, declared: StoredTypeRef): Boolean =
        actual.kind == declared.kind && actual.isNullable == declared.isNullable &&
            actual.target.forProperty(actual.kind) == declared.target.forProperty(declared.kind) &&
            actual.arguments.size == declared.arguments.size &&
            actual.arguments.indices.all { matches(actual.arguments[it], declared.arguments[it]) }

    return typeId == expected.typeId && arguments.size == expected.arguments.size &&
        arguments.indices.all { matches(arguments[it], expected.arguments[it]) }
}
