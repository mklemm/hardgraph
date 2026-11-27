/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.store

import java.util.concurrent.ConcurrentHashMap
import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.ClassRegistry

/** Exact revisions known to exist in this store, and the heads each write layout depends on. */
internal class PublishedSchema(private val registry: ClassRegistry, store: ByteStore) {
    private val published = ConcurrentHashMap.newKeySet<VersionId>()
    private val dependencies = ConcurrentHashMap<VersionId, Set<VersionId>>()

    init {
        store.session().use { session ->
            registry.classes.filter { session.schemaHead(it.id.objectId) == it.id }
                .forEach { published.add(it.id) }
        }
    }

    fun remember(ids: Collection<VersionId>) { published.addAll(ids) }

    fun requiredHeads(layout: ClassLayout<*>): Set<VersionId> =
        dependencies.computeIfAbsent(layout.id) {
            val closure = PendingSchemaChanges(registry, StorePartition.Objects)
            closure.collect(layout)
            for (id in closure.layoutIds) {
                check(id in published) {
                    "Unpublished layout ${registry.layoutById(id)?.kClass?.qualifiedName} ($id). Call publishSchema() before writing."
                }
            }
            closure.layoutIds.toSet()
        }
}
