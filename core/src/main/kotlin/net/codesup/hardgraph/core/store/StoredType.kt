/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.store

import net.codesup.hardgraph.core.meta.persistent.fixedClassRegistryMetaId
import net.codesup.hardgraph.core.meta.persistent.StoredTypeRef

/**
 * Identifies a record’s exact schema revision and the concrete generic arguments supplied when
 * its payload was encoded.
 *
 * @property typeId Exact class layout revision selected by the writer.
 * @property arguments Concrete stored generic arguments in the order expected by the codec.
 */
data class StoredType(
    val typeId: VersionId,
    val arguments: List<StoredTypeRef> = emptyList(),
) {
    /**
     * Builds sequence or map arguments, placing the map key before its value when [mapKeyType] is supplied.
     *
     * @param typeId Exact class layout revision selected by the writer.
     * @param elementType Sequence element or map value type, or null when there are no type arguments.
     * @param mapKeyType Map key type, or null for a non-map binding.
     */
    constructor(typeId: VersionId, elementType: StoredTypeRef?, mapKeyType: StoredTypeRef? = null) :
        this(typeId, listOfNotNull(mapKeyType, elementType)) {
        require(mapKeyType == null || elementType != null) { "A stored map requires a value type" }
    }

    /** Last stored argument, or null when absent. For maps this is the value type. */
    val elementType: StoredTypeRef? get() = arguments.lastOrNull()
    /** First argument when exactly two arguments are present, or null otherwise. */
    val mapKeyType: StoredTypeRef? get() = arguments.firstOrNull().takeIf { arguments.size == 2 }
}

/** Layout descriptors in the metadata partition persist for the lifetime of the store. */
fun StoredType.isPublishedLayout(partition: StorePartition): Boolean =
    partition == StorePartition.Meta && typeId.objectId == fixedClassRegistryMetaId
