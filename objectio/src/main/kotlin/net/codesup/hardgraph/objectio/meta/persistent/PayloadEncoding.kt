/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.meta.persistent

import net.codesup.hardgraph.objectio.meta.ProviderId
import net.codesup.hardgraph.objectio.meta.TypeRefTarget

/** The non-null body of a record or inline value, after any runtime type tag. */
sealed interface PayloadEncoding {
    data object OrderedProperties : PayloadEncoding
    data class Sequence(val element: StoredTypeRef) : PayloadEncoding
    data class MapEntries(val key: StoredTypeRef, val value: StoredTypeRef) : PayloadEncoding
    data class EnumByName(val symbols: List<String>) : PayloadEncoding
    data class Codec(val formatId: String, val formatVersion: UInt) : PayloadEncoding {
        init { require(formatId.isNotBlank()) }
    }
}

internal fun parameterSlot(index: Int) = StoredTypeRef(TypeRefTarget.Parameter(index), false, null)

internal val PayloadEncoding.isContainer: Boolean
    get() = this is PayloadEncoding.Sequence || this is PayloadEncoding.MapEntries

internal val PayloadEncoding.Codec.providerKey get() = ProviderId(formatId, formatVersion)
