/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs.impl

import net.codesup.hardgraph.core.meta.ProviderId
import net.codesup.hardgraph.core.meta.Identifiable
import net.codesup.hardgraph.core.store.VersionId
import net.codesup.hardgraph.core.IdentityManager
import java.lang.ref.Reference
import java.lang.ref.ReferenceQueue
import java.lang.ref.WeakReference
import java.util.UUID

/** Shares revision IDs across sessions using weak JVM identity keys and atomic per-manager assignment. */
class ReferenceTableIdentityManager<T : Any> : IdentityManager<T> {
    override val providerId: ProviderId? get() = null
    private val collected = ReferenceQueue<Any>()
    private val references = HashMap<IdentityKey, VersionId>()

    private class IdentityKey(instance: Any, queue: ReferenceQueue<Any>) : WeakReference<Any>(instance, queue) {
        private val hash = System.identityHashCode(instance)
        override fun hashCode(): Int = hash

        override fun equals(other: Any?): Boolean {
            if (this === other) return true // A queued key can still remove its own entry.
            val instance = get() ?: return false
            return other is IdentityKey && other.refersTo(instance)
        }
    }

    override fun obtainId(any: T): VersionId = withKey(any) { key ->
        references.getOrPut(key) { VersionId((any as? Identifiable)?.id ?: UUID.randomUUID()) }
    }

    override fun assignId(any: T, id: VersionId) = withKey(any) { key ->
        references[key] = id
    }

    private inline fun <R> withKey(instance: T, action: (IdentityKey) -> R): R = synchronized(references) {
        while (true) {
            val stale = collected.poll() ?: break
            references.remove(stale)
        }
        try {
            action(IdentityKey(instance, collected))
        } finally {
            Reference.reachabilityFence(instance)
        }
    }
}
