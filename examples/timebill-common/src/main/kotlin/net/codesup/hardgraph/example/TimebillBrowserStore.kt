/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.example

import net.codesup.hardgraph.core.meta.ProviderId
import net.codesup.hardgraph.core.meta.TypeRef
import net.codesup.hardgraph.core.meta.TypeRefTarget
import net.codesup.hardgraph.core.meta.persistent.PayloadEncoding
import net.codesup.hardgraph.core.store.*
import net.codesup.hardgraph.maintenance.ClassLayoutDiagram
import net.codesup.hardgraph.timebill.registerTimebillModel
import net.codesup.hardgraph.timebill.model.Workspace
import net.codesup.hardgraph.timebill.model.BinaryValue
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path

/** Shared schema publication, index setup, and diagram queries for the Timebill examples. */
abstract class TimebillBrowserStore {
    private lateinit var store: ObjectStore
    protected open fun objectStore(): ObjectStore = store
    private lateinit var revisions: Map<VersionId, String>

    protected open fun openStore(path: Path) {
        Files.createDirectories(path.toAbsolutePath().parent)
        val provider = ProviderId("demo.workspaces", 1u)
        store = ObjectStoreBootstrap.open(path) {
            registerTimebillModel()
            indexProvider(provider, Workspace::class, ProviderId("utf8", 1u)) { listOf(IndexKey.text("all")) }
        }
        try {
            val bytes = store.byteStore
            store.publishSchema()
            if (bytes.session().use { it.indexes().none { index -> index.name == "workspaces" } })
                store.createIndex("workspaces", provider)
            revisions = bytes.readSchema().classLayouts.associate { it.id to it.layout.className }
        } catch (failure: Throwable) {
            store.close()
            throw failure
        }
    }

    open fun statistics() = store.byteStore.statistics()
    open fun indexKeys(name: String) = store.byteStore.session().use { session ->
        if (session.indexes().none { it.name == name }) null else session.indexKeys(name)
    }

    open fun indexedRevisions(name: String, key: IndexKey) = store.byteStore.session().use { session ->
        if (session.indexes().none { it.name == name }) null else session.lookupIndex(name, key)
    }

    open fun layouts() = revisions
    open fun diagram(id: VersionId): String? {
        if (id !in revisions) return null
        val layout = store.classRegistry.layoutFor(TypeRef<Any>(TypeRefTarget.Layout(id), false, null))
        return ClassLayoutDiagram(store.classRegistry).render(layout)
    }

    open fun objects(): Map<VersionId, String> = store.byteStore.session().use { session ->
        session.queryBytes { type, _, _ -> isTimebillLayout(type) }
            .associate { (id, record) -> id to revisions.getValue(record.type.typeId) }
    }

    private fun isTimebillLayout(type: StoredType) =
        revisions[type.typeId]?.substringBeforeLast('.') == Workspace::class.java.packageName

    open fun objectDiagram(id: VersionId, includeHeader: Boolean): String? = store.byteStore.session().use { session ->
        if (session.probeType(id) == null) return@use null
        val diagram = ClassLayoutDiagram(store.classRegistry, mapOf(
            PayloadEncoding.Codec(URI::class.java.name, 1u) to { getString() },
            PayloadEncoding.Codec(BinaryValue::class.java.name, 1u) to { getByteArray() },
        ))
        diagram.render(id, session, includeHeader)
    }

    protected open fun closeStore() = store.close()
}
