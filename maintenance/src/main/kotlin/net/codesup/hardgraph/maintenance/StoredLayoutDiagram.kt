/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */
package net.codesup.hardgraph.maintenance

import net.codesup.hardgraph.core.DataSource
import net.codesup.hardgraph.core.meta.TypeRef
import net.codesup.hardgraph.core.meta.persistent.PayloadEncoding
import net.codesup.hardgraph.core.meta.persistent.StoredTypeRef
import net.codesup.hardgraph.core.store.StoredObject
import net.codesup.hardgraph.core.store.VersionId
import net.codesup.hardgraph.core.meta.TypeRefTarget
import net.codesup.hardgraph.core.meta.persistent.StoredClassLayout
import net.codesup.hardgraph.core.meta.persistent.StoredSchema
import java.net.URI
import java.util.UUID

/** Renders published schema revisions directly, including revisions without a JVM read binding. */
class StoredLayoutDiagram(private val schema: StoredSchema) {
    private fun describe(revision: StoredClassLayout): DiagramLayout {
        val layout = revision.layout
        return DiagramLayout(revision.id, layout.className, layout.className.substringAfterLast('.').substringAfterLast('$'),
            layout.kind, layout.payloadEncoding, layout.inlineTypeTag) {
            schema.orderedProperties(revision.id).filter { it.transientDefault == null }
        }
    }

    /** Shows [revision] and referenced layouts through [maxDepth] hops, with optional page navigation [links]. */
    fun renderHtml(revision: StoredClassLayout, maxDepth: Int = 0, links: Map<String, URI> = emptyMap()): String =
        renderHtml(revision, maxDepth, links, stylesheet = null)

    /** Embeds the host application's [stylesheet] after the standalone diagram styles. */
    fun renderHtml(revision: StoredClassLayout, maxDepth: Int = 0, links: Map<String, URI> = emptyMap(), stylesheet: URI?): String {
        return DeclaredDiagram(::resolve).renderHtml(describe(revision), maxDepth, links = links, stylesheet = stylesheet)
    }

    /** Measures the stored payload with its optional MVStore header. [referenceLink] receives a history UUID
     * and an exact revision for hard references, or null for soft references. */
    fun renderRecord(id: VersionId, record: StoredObject,
                     scalarReaders: Map<PayloadEncoding.Codec, DataSource.(List<StoredTypeRef>) -> Any> = emptyMap(),
                     mvStoreHeader: ByteArray? = null, referenceLink: ((UUID, UUID?) -> URI)? = null): String {
        val layout = requireNotNull(schema.layout(record.type.typeId))
        return renderRevision(describe(layout), ::resolve, record, id, scalarReaders, mvStoreHeader, referenceLink)
    }

    private fun resolve(ref: TypeRef<*>): DiagramLayout? =
        when (val target = ref.target) {
            is TypeRefTarget.Layout -> schema.layout(target.id)
            is TypeRefTarget.History -> schema.history(target.objectId).lastOrNull()
            else -> null
        }?.let(::describe)
}
