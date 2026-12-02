/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.maintenance

import net.codesup.hardgraph.core.meta.*
import net.codesup.hardgraph.core.meta.persistent.*
import net.codesup.hardgraph.core.store.VersionId
import net.codesup.hardgraph.core.store.ByteStoreSession
import net.codesup.hardgraph.core.store.StoredObject
import net.codesup.hardgraph.core.DataSource
import net.codesup.hardgraph.mvstore.mvRecordHeader

/**
 * Renders the object payload for an exact [ClassLayout] as a self-contained SVG. The registry
 * resolves referenced layouts and inherited fields. Optional type arguments to [render] bind generic roots.
 * Record envelopes and out-of-line reference targets are outside the payload.
 */
class ClassLayoutDiagram(
    private val registry: ClassRegistry,
    private val scalarReaders: Map<PayloadEncoding.Codec, DataSource.(List<StoredTypeRef>) -> Any> = emptyMap(),
) {
    private fun describe(layout: ClassLayout<*>) = DiagramLayout(layout.id, layout.kClass.java.name,
        layout.kClass.simpleName ?: layout.kClass.java.name, layout.kind, layout.payloadEncoding, layout.inlineTypeTag,
        layout.fixedCollectionArguments, layout.codecFactory) { registry.fieldsInWireOrder(layout) }

    private val declared = DeclaredDiagram { describe(registry.layoutFor(it)) }

    /** Renders the declared payload as a single SVG band. */
    fun render(layout: ClassLayout<*>, arguments: List<TypeRef<*>> = emptyList()): String =
        declared.render(describe(layout), arguments)

    /** Renders the selected layout and its referenced layouts up to [maxDepth] in a scrollable HTML page. */
    fun renderHtml(layout: ClassLayout<*>, maxDepth: Int, arguments: List<TypeRef<*>> = emptyList()): String =
        declared.renderHtml(describe(layout), maxDepth, arguments)

    /** Reads an exact revision, optionally prefixing its payload with the MVStore map value header. */
    @JvmOverloads
    fun render(revision: VersionId, session: ByteStoreSession, includeHeader: Boolean = false): String =
        renderRecord(session.load(revision), revision, includeHeader)

    /** Measures a loaded record. Set [includeHeader] to show its MVStore representation. */
    @JvmOverloads
    fun render(record: StoredObject, includeHeader: Boolean = false): String = renderRecord(record, null, includeHeader)

    private fun renderRecord(record: StoredObject, revision: VersionId?, includeHeader: Boolean): String {
        val layout = registry.layoutFor(TypeRef<Any>(record.type.typeId, false, TypeKind.ValueType))
        return renderRevision(describe(layout), { describe(registry.layoutFor(it)) }, record, revision, scalarReaders,
            if (includeHeader) record.mvRecordHeader() else null)
    }
}
