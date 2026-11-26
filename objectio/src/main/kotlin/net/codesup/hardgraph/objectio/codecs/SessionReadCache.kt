/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.store.StoredObject
import net.codesup.hardgraph.objectio.store.StoredType
import net.codesup.hardgraph.objectio.store.VersionId

/** Shares decoded instances across a graph read, optionally retaining them for subsequent session reads. */
internal class SessionReadCache(private val retainSessionReads: Boolean) {
    private data class Entry(val type: StoredType, val instance: Any)

    private class Scope {
        val entries = mutableMapOf<VersionId, Entry>()
        val additions = mutableListOf<VersionId>()
        val decoding = linkedMapOf<VersionId, StoredType>()
    }

    private val retained = mutableMapOf<VersionId, Entry>()
    private var scope: Scope? = null
    val hasScope: Boolean get() = scope != null

    fun <T> withScope(read: () -> T): T {
        if (hasScope) return read()
        val active = Scope()
        scope = active
        try {
            return read().also { if (retainSessionReads) retained.putAll(active.entries) }
        } finally {
            scope = null
        }
    }

    fun publish(id: VersionId, instance: Any) {
        val active = scope ?: return
        val type = active.decoding[id] ?: return // Inline values have no record of their own.
        check(active.entries.putIfAbsent(id, Entry(type, instance)) == null) { "Instance already published for $id" }
        active.additions.add(id)
    }

    fun <T : Any> load(
        id: VersionId,
        readRecord: () -> StoredObject,
        onHit: (StoredType, Any) -> T,
        decode: (StoredObject) -> T,
    ): T = withScope {
        val active = checkNotNull(scope)
        val cached = active.entries[id] ?: retained[id]
        if (cached != null) return@withScope onHit(cached.type, cached.instance)

        check(id !in active.decoding) {
            "Cannot construct cyclic reference: ${(active.decoding.keys.toList() + id).joinToString(" -> ")}; builder for $id has no early instance"
        }
        val record = readRecord()
        val checkpoint = active.additions.size
        active.decoding[id] = record.type
        try {
            val instance = decode(record)
            val early = active.entries.putIfAbsent(id, Entry(record.type, instance))
            if (early == null) active.additions.add(id)
            check(early == null || early.instance === instance) { "Builder replaced its early instance for $id" }
            instance
        } catch (failure: Throwable) {
            while (active.additions.size > checkpoint) active.entries.remove(active.additions.removeLast())
            throw failure
        } finally {
            active.decoding.remove(id)
        }
    }

    fun evict(id: VersionId) {
        scope?.entries?.remove(id)
        retained.remove(id)
    }

    fun clear() {
        scope = null
        retained.clear()
    }
}
