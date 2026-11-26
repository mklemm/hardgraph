/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.meta.persistent

import net.codesup.hardgraph.objectio.meta.ClassKind
import net.codesup.hardgraph.objectio.meta.ClassModality
import net.codesup.hardgraph.objectio.meta.ProviderId
import net.codesup.hardgraph.objectio.meta.TypeBound
import net.codesup.hardgraph.objectio.meta.TypeKind
import net.codesup.hardgraph.objectio.meta.TypeParameter

/**
 * Describes one schema revision independently of its JVM binding, including declared fields and
 * supertypes, payload encoding, and provider selections.
 */
data class StoredClassLayoutStructure(
    val className: String,
    val propertyLayouts: List<StoredPropertyLayout>,
    val kind: TypeKind = TypeKind.ReferenceType,
    val payloadEncoding: PayloadEncoding = PayloadEncoding.OrderedProperties,
    val inlineTypeTag: InlineTypeTag = InlineTypeTag.None,
    val codecProvider: ProviderId? = null,
    val builderProvider: ProviderId? = null,
    val identityProvider: ProviderId? = null,
    val rawCodecOverride: Boolean = false,
    val typeParameters: List<TypeParameter> = emptyList(),
    val supertypes: List<TypeBound> = emptyList(),
    val inheritedPropertyNames: List<String> = emptyList(),
    val classKind: ClassKind = ClassKind.Class,
    val modality: ClassModality = ClassModality.Final,
) {
    init {
        require(typeParameters.indices.all { typeParameters[it].index == it }) {
            "Type parameter indices for $className must match declaration order"
        }
    }
}

internal val StoredClassLayoutStructure.requiresProvider: Boolean get() =
    codecProvider != null || builderProvider != null || identityProvider != null || payloadEncoding is PayloadEncoding.Codec
