/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.api.store

import net.codesup.hardgraph.api.meta.persistent.fixedClassRegistryMetaId
import net.codesup.hardgraph.api.meta.persistent.StoredTypeRef

/**
 * Identifies a record’s exact schema revision and the concrete generic arguments supplied when
 * its payload was encoded.
 */
data class StoredType(
    val typeId: VersionId,
    val arguments: List<StoredTypeRef> = emptyList(),
) {
    /** Builds sequence or map arguments, placing the map key before its value when [mapKeyType] is supplied. */
    constructor(typeId: VersionId, elementType: StoredTypeRef?, mapKeyType: StoredTypeRef? = null) :
        this(typeId, listOfNotNull(mapKeyType, elementType)) {
        require(mapKeyType == null || elementType != null) { "A stored map requires a value type" }
    }

    val elementType: StoredTypeRef? get() = arguments.lastOrNull()
    val mapKeyType: StoredTypeRef? get() = arguments.firstOrNull().takeIf { arguments.size == 2 }
}

/** Layout descriptors in the metadata partition persist for the lifetime of the store. */
fun StoredType.isPublishedLayout(partition: StorePartition): Boolean =
    partition == StorePartition.Meta && typeId.objectId == fixedClassRegistryMetaId
