/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.store

/**
 * Contains the record header’s type information, the encoded payload bytes, and the revision’s
 * root-pin status, incoming hard-reference count and outgoing hard-reference occurrences.
 *
 * @property type Layout revision and generic arguments used to encode this record.
 * @property bytes Encoded payload, excluding the storage header.
 * @property pinned Whether the revision is retained as a root independently of incoming references.
 * @property incomingReferences Number of incoming hard-reference occurrences targeting this exact revision.
 * @property hardReferences Outgoing target revision IDs, one entry per hard-reference occurrence in the payload.
 */
data class StoredObject(
    val type: StoredType,
    val bytes: ByteArray,
    val pinned: Boolean = false,
    val incomingReferences: Long = 0,
    val hardReferences: List<VersionId> = emptyList(),
)

/** Verifies an idempotent insertion against the immutable part of the stored revision. */
fun StoredObject.requireSameRevision(id: VersionId, other: StoredObject) {
    check(type == other.type && bytes.contentEquals(other.bytes) && hardReferences == other.hardReferences) {
        "Object version $id already contains different data"
    }
}
