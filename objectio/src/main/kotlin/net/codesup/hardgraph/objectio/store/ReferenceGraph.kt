/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.store

/** Maintains exact-revision edge multiplicities within one partition of a storage transaction. */
class ReferenceGraph(
    private val lock: (VersionId) -> StoredObject?,
    private val update: (VersionId, StoredObject) -> Unit,
    private val remove: (VersionId) -> Unit,
) {
    /** Called exactly once for a newly inserted source revision. */
    fun retain(targets: List<VersionId>) {
        for ((id, occurrences) in targets.groupingBy { it }.eachCount()) {
            val target = checkNotNull(lock(id)) { "Missing hard-reference target $id" }
            update(id, target.copy(incomingReferences = Math.addExact(target.incomingReferences, occurrences.toLong())))
        }
    }

    /** Releases the root pin, then follows edges only from rows actually removed. */
    fun delete(root: VersionId): List<VersionId> {
        val record = lock(root) ?: return emptyList()
        if (record.incomingReferences > 0) {
            if (record.pinned) update(root, record.copy(pinned = false))
            return emptyList()
        }
        val pending = ArrayDeque<Pair<VersionId, StoredObject>>()
        pending.add(root to record)
        val removed = mutableListOf<VersionId>()
        while (pending.isNotEmpty()) {
            val (id, source) = pending.removeLast()
            remove(id)
            removed.add(id)
            for ((child, occurrences) in source.hardReferences.groupingBy { it }.eachCount()) {
                val target = checkNotNull(lock(child)) { "Dangling hard reference from $id to $child" }
                val remaining = target.incomingReferences - occurrences
                check(remaining >= 0) { "Invalid reference count for $child from $id" }
                val updated = target.copy(incomingReferences = remaining)
                if (remaining == 0L && !target.pinned) pending.add(child to updated)
                else update(child, updated)
            }
        }
        return removed
    }
}
