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
    data class Content(val root: net.codesup.hardgraph.objectio.meta.persistent.Content<StoredTypeRef>) : PayloadEncoding
    /** An inspectable scalar body. The format still selects the specialized reader and writer. */
    data class DescribedCodec(val format: Codec, val root: net.codesup.hardgraph.objectio.meta.persistent.Content<StoredTypeRef>) : PayloadEncoding
    data class EnumByName(val symbols: List<String>) : PayloadEncoding
    data class Codec(val formatId: String, val formatVersion: UInt) : PayloadEncoding {
        init { require(formatId.isNotBlank()) }
    }
}

internal fun parameterSlot(index: Int) = StoredTypeRef(TypeRefTarget.Parameter(index), false, null)

internal val PayloadEncoding.Codec.providerKey get() = ProviderId(formatId, formatVersion)

internal val PayloadEncoding.scalarFormat: PayloadEncoding.Codec? get() = when (this) {
    is PayloadEncoding.DescribedCodec -> format
    is PayloadEncoding.Codec -> this
    else -> null
}

internal val PayloadEncoding.contentRoot get() = when (this) {
    is PayloadEncoding.DescribedCodec -> root
    is PayloadEncoding.Content -> root
    else -> null
}
