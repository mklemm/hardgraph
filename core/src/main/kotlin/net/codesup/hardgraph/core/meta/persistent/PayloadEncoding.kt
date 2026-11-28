/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.meta.persistent

import net.codesup.hardgraph.core.meta.ProviderId
import net.codesup.hardgraph.core.meta.TypeRefTarget

/** The non-null body of a record or inline value, after any runtime type tag. */
sealed interface PayloadEncoding {
    data object OrderedProperties : PayloadEncoding
    /**
     * @property root Root descriptor for the ordered slots, groups and repetitions of this payload.
     */
    data class Content(val root: net.codesup.hardgraph.core.meta.persistent.Content<StoredTypeRef>) : PayloadEncoding
    /**
     * An inspectable scalar body. The format still selects the specialized reader and writer.
     *
     * @property format Identity of the specialized codec that actually reads and writes the bytes.
     * @property root Structural description of the same bytes for schema inspection.
     */
    data class DescribedCodec(val format: Codec, val root: net.codesup.hardgraph.core.meta.persistent.Content<StoredTypeRef>) : PayloadEncoding
    /**
     * @property symbols Enum constant names accepted by this wire format.
     */
    data class EnumByName(val symbols: List<String>) : PayloadEncoding
    /**
     * @property formatId Stable name used to bind the wire format to a reader or writer.
     * @property formatVersion Compatibility version of the named wire format.
     */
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
