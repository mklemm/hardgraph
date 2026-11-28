/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.meta.persistent

import net.codesup.hardgraph.core.meta.PropertyId
import net.codesup.hardgraph.core.meta.ClassKind
import net.codesup.hardgraph.core.meta.ClassModality
import net.codesup.hardgraph.core.meta.ProviderId
import net.codesup.hardgraph.core.meta.TypeBound
import net.codesup.hardgraph.core.meta.TypeKind
import net.codesup.hardgraph.core.meta.TypeParameter

/**
 * Describes one schema revision independently of its JVM binding, including declared fields and
 * supertypes, payload encoding, and provider selections.
 *
 * @property className Stored JVM binary class name used for model lookup and historical binding.
 * @property propertyLayouts Persistent properties declared by this class. Inherited fields are resolved through supertypes.
 * @property kind Default storage rule for uses of the class.
 * @property payloadEncoding Format of the non-null payload after any runtime layout tag.
 * @property inlineTypeTag Tag policy for inline occurrences of this layout.
 * @property codecProvider Selected codec factory identity, or null if no named provider was selected.
 * @property builderProvider Selected object builder factory identity, or null if no named provider was selected.
 * @property identityProvider Selected identity manager provider, or null if no named provider was selected.
 * @property rawCodecOverride Whether this layout uses a custom payload encoder or decoder override.
 * @property typeParameters Generic parameter declarations in positional binding order.
 * @property supertypes Direct supertype layout references and their declared arguments.
 * @property classKind Stored declaration category used to distinguish classes, interfaces and other kinds.
 * @property modality Kotlin declaration modality recorded for this schema revision.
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
    /** Complete wire order for mixed declared and inherited fields. Empty uses declaration order. */
    val propertyOrder: List<PropertyId> = emptyList(),
    val classKind: ClassKind = ClassKind.Class,
    val modality: ClassModality = ClassModality.Final,
) {
    init {
        require(propertyLayouts.distinctBy { it.localId }.size == propertyLayouts.size) { "Duplicate field ID on $className" }
        require(propertyOrder.distinct().size == propertyOrder.size) { "Duplicate wire slot on $className" }
        require(typeParameters.indices.all { typeParameters[it].index == it }) {
            "Type parameter indices for $className must match declaration order"
        }
    }
}

internal val StoredClassLayoutStructure.requiresProvider: Boolean get() =
    codecProvider != null || builderProvider != null || identityProvider != null || payloadEncoding.scalarFormat != null ||
        propertyLayouts.any { it.defaultSupplierId != null }
