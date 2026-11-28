/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.store

/**
 * Maintains exact-revision edge multiplicities within one partition of a storage transaction.
 *
 * @param lock Locks an exact revision in this transaction and returns its current record, or null if absent.
 * @param update Persists an updated record under the supplied revision ID in the same transaction.
 * @param remove Removes the specified revision and its index memberships from this transaction's partition.
 */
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

    /** Sweeps the object partition of an exclusive transaction, using only pin flags and hard edges for tracing. */
    fun collectGarbage(
        revisions: Sequence<Pair<VersionId, Boolean>>,
        outgoing: (VersionId) -> List<VersionId>,
    ): Long {
        val unreachable = mutableSetOf<VersionId>()
        val pending = ArrayDeque<VersionId>()
        for ((id, pinned) in revisions) {
            if (pinned) pending.addLast(id) else unreachable.add(id)
        }
        while (pending.isNotEmpty()) {
            for (target in outgoing(pending.removeLast())) {
                if (unreachable.remove(target)) pending.addLast(target)
            }
        }

        val released = mutableMapOf<VersionId, Long>()
        for (id in unreachable) {
            for (target in outgoing(id)) {
                if (target !in unreachable) released.merge(target, 1L, Math::addExact)
            }
            remove(id)
        }
        for ((id, count) in released) {
            val survivor = checkNotNull(lock(id)) { "Missing hard-reference target $id" }
            check(survivor.incomingReferences >= count) { "Invalid reference count for $id" }
            update(id, survivor.copy(incomingReferences = survivor.incomingReferences - count))
        }
        return unreachable.size.toLong()
    }

    /** Releases the root pin, then follows edges only from rows actually removed. */
    fun delete(root: VersionId, partition: StorePartition = StorePartition.Objects): List<VersionId> {
        val record = lock(root) ?: return emptyList()
        check(!record.type.isPublishedLayout(partition)) { "Cannot delete published layout $root" }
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
                if (remaining == 0L && !target.pinned && !target.type.isPublishedLayout(partition)) pending.add(child to updated)
                else update(child, updated)
            }
        }
        return removed
    }
}
