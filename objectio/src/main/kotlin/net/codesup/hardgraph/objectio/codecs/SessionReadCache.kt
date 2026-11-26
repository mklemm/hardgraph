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
        val inProgress = mutableSetOf<VersionId>()
    }

    private var scope: Scope? = null
    val hasScope: Boolean get() = scope != null

    fun <T> withScope(read: () -> T): T {
        if (hasScope) return read()
        scope = Scope()
        try {
            return read()
        } finally {
            if (!retainSessionReads) clear()
        }
    }

    fun <T : Any> load(
        id: VersionId,
        readRecord: () -> StoredObject,
        onHit: (StoredType, Any) -> T,
        decode: (StoredObject) -> T,
    ): T = withScope {
        val active = checkNotNull(scope)
        val cached = active.entries[id]
        if (cached != null) return@withScope onHit(cached.type, cached.instance)

        check(active.inProgress.add(id)) { "Cannot construct cyclic reference to object $id" }
        try {
            val record = readRecord()
            val instance = decode(record)
            active.entries[id] = Entry(record.type, instance)
            instance
        } finally {
            active.inProgress.remove(id)
        }
    }

    fun evict(id: VersionId) {
        scope?.entries?.remove(id)
    }

    fun clear() {
        scope = null
    }
}
