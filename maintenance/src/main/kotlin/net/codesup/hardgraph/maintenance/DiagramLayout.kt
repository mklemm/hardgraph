/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.maintenance

import net.codesup.hardgraph.core.codecs.CodecFactory
import net.codesup.hardgraph.core.meta.TypeKind
import net.codesup.hardgraph.core.meta.TypeRef
import net.codesup.hardgraph.core.meta.persistent.*
import net.codesup.hardgraph.core.store.VersionId

/** Inputs needed to draw a declared band, independent of the availability of domain classes. */
internal class DiagramLayout(
    val id: VersionId,
    val className: String,
    val simpleName: String,
    val kind: TypeKind,
    val payloadEncoding: PayloadEncoding,
    val inlineTypeTag: InlineTypeTag,
    val fixedCollectionArguments: List<TypeRef<*>> = emptyList(),
    val codecFactory: CodecFactory<*>? = null,
    val fields: () -> List<StoredPropertyLayout>,
)
